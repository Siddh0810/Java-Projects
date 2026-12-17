package com.familywealth.importer.service;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.importer.entity.ImportMapping;
import com.familywealth.importer.parse.ReferenceResolver;
import com.familywealth.importer.parse.TypeParser;
import com.familywealth.importer.parse.ValueParsers.ValueException;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.transaction.domain.TransactionType;

import java.util.*;

/**
 * Database-backed {@link ReferenceResolver} for one staging run. Looks up remembered mappings
 * first, then exact matches only (ISIN, scheme code, symbol + exchange, exact name). Results are
 * cached so a 5,000-row trade book does not hit the database 5,000 times per column.
 */
class DbReferenceResolver implements ReferenceResolver {
    private final Long defaultMemberId;
    private final Long defaultAccountId;
    private final String defaultExchange;
    private final Set<Long> allowedMemberIds;
    private final boolean requireEdit;
    private final List<FamilyMember> members;
    private final List<InvestmentAccount> accounts;
    private final InstrumentRepository instruments;
    private final Long householdId;
    private final Map<String, ImportMapping> mappings = new HashMap<>();

    private final Map<String, Ref> memberCache = new HashMap<>();
    private final Map<String, Ref> accountCache = new HashMap<>();
    private final Map<String, InstrumentMatch> instrumentCache = new HashMap<>();

    DbReferenceResolver(String sourceCode, Long defaultMemberId, Long defaultAccountId, String defaultExchange,
                        Set<Long> allowedMemberIds, boolean requireEdit, Long householdId, FamilyMemberRepository memberRepo,
                        InvestmentAccountRepository accountRepo, InstrumentRepository instruments, List<ImportMapping> allMappings) {
        this.defaultMemberId = defaultMemberId;
        this.defaultAccountId = defaultAccountId;
        this.defaultExchange = defaultExchange;
        this.allowedMemberIds = allowedMemberIds;
        this.requireEdit = requireEdit;
        // Only this household's members and accounts: a name in a file must never match another family's member.
        this.members = memberRepo.findByHouseholdIdAndDeletedAtIsNullOrderByIdAsc(householdId);
        Set<Long> householdMembers = new HashSet<>();
        this.members.forEach(m -> householdMembers.add(m.getId()));
        this.accounts = accountRepo.findByDeletedAtIsNullOrderByNameAsc().stream()
                .filter(a -> a.getOwners().stream().anyMatch(o -> householdMembers.contains(o.getFamilyMemberId()))).toList();
        this.instruments = instruments;
        this.householdId = householdId;
        // Mappings for this source win over the same value mapped for another source.
        allMappings.stream().filter(m -> !m.getSourceCode().equals(sourceCode)).forEach(m -> mappings.put(mapKey(m.getMappingType(), m.getSourceValue()), m));
        allMappings.stream().filter(m -> m.getSourceCode().equals(sourceCode)).forEach(m -> mappings.put(mapKey(m.getMappingType(), m.getSourceValue()), m));
    }

    /** Shared instruments, and this household's private ones; never another family's private instruments. */
    private List<Instrument> usable(List<Instrument> found) { return found.stream().filter(this::usable).toList(); }

    private boolean usable(Instrument i) { return i.getHouseholdId() == null || i.getHouseholdId().equals(householdId); }

    static String normalizeValue(ImportMapping.Type type, String value) {
        String v = value.strip().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        return type == ImportMapping.Type.TRANSACTION_TYPE ? TypeParser.key(v).toUpperCase(Locale.ROOT) : v;
    }

    private static String mapKey(ImportMapping.Type type, String value) {
        return type + "|" + normalizeValue(type, value);
    }

    @Override
    public Ref member(String value) {
        return memberCache.computeIfAbsent(value == null ? "\0" : value.toUpperCase(Locale.ROOT), k -> resolveMember(value));
    }

    private Ref resolveMember(String value) {
        Long id;
        if (value == null) {
            if (defaultMemberId == null) throw new ValueException("MEMBER_REQUIRED", "No family member column in the file and no default member selected");
            id = defaultMemberId;
        } else {
            ImportMapping m = mappings.get(mapKey(ImportMapping.Type.MEMBER, value));
            if (m != null) {
                id = m.getTargetId();
            } else {
                List<FamilyMember> found = members.stream().filter(f -> f.getFullName().equalsIgnoreCase(value.strip())).toList();
                if (found.isEmpty()) throw new ValueException("UNKNOWN_MEMBER", "Family member '" + value + "' was not found. Map it to a member and re-validate.");
                if (found.size() > 1) throw new ValueException("AMBIGUOUS_MEMBER", "More than one family member is named '" + value + "'. Map it to the right one.");
                id = found.getFirst().getId();
            }
        }
        if (!allowedMemberIds.contains(id)) {
            throw new ValueException("NO_PERMISSION", requireEdit
                    ? "You do not have permission to record transactions for this family member"
                    : "You do not have access to this family member");
        }
        Long finalId = id;
        String name = members.stream().filter(f -> f.getId().equals(finalId)).map(FamilyMember::getFullName).findFirst()
                .orElseThrow(() -> new ValueException("UNKNOWN_MEMBER", "Family member #" + finalId + " no longer exists"));
        return new Ref(id, name);
    }

    @Override
    public Ref account(String value, Long memberId) {
        return accountCache.computeIfAbsent(memberId + "|" + (value == null ? "\0" : value.toUpperCase(Locale.ROOT)), k -> resolveAccount(value, memberId));
    }

    private Ref resolveAccount(String value, Long memberId) {
        InvestmentAccount account;
        if (value == null) {
            if (defaultAccountId == null) throw new ValueException("ACCOUNT_REQUIRED", "No account column in the file and no default account selected");
            account = byId(defaultAccountId);
        } else {
            ImportMapping m = mappings.get(mapKey(ImportMapping.Type.ACCOUNT, value));
            if (m != null) {
                account = byId(m.getTargetId());
            } else {
                String v = value.strip();
                List<InvestmentAccount> owned = accounts.stream().filter(a -> a.isOwnedBy(memberId)).toList();
                List<InvestmentAccount> found = owned.stream().filter(a -> a.getName().equalsIgnoreCase(v)).toList();
                if (found.isEmpty() && v.length() >= 4) {
                    String last4 = v.substring(v.length() - 4);
                    found = owned.stream().filter(a -> a.getAccountRefMasked() != null && a.getAccountRefMasked().endsWith(last4)).toList();
                }
                if (found.isEmpty()) throw new ValueException("UNKNOWN_ACCOUNT", "Account '" + value + "' was not found for this member. Map it to an account and re-validate.");
                if (found.size() > 1) throw new ValueException("AMBIGUOUS_ACCOUNT", "'" + value + "' matches more than one account. Map it to the right one.");
                account = found.getFirst();
            }
        }
        if (!account.isOwnedBy(memberId)) {
            throw new ValueException("MEMBER_NOT_ACCOUNT_OWNER", "The family member is not an owner of account '" + account.getName() + "'");
        }
        return new Ref(account.getId(), account.getName());
    }

    private InvestmentAccount byId(Long id) {
        return accounts.stream().filter(a -> a.getId().equals(id)).findFirst()
                .orElseThrow(() -> new ValueException("UNKNOWN_ACCOUNT", "Account #" + id + " no longer exists"));
    }

    @Override
    public InstrumentMatch instrument(InstrumentRef ref) {
        return instrumentCache.computeIfAbsent(ref.mappingKey() + "|" + ref.exchange(), k -> resolveInstrument(ref));
    }

    private InstrumentMatch resolveInstrument(InstrumentRef ref) {
        ImportMapping m = mappings.get(mapKey(ImportMapping.Type.INSTRUMENT, ref.mappingKey()));
        if (m != null) {
            return instruments.findById(m.getTargetId()).filter(i -> usable(i)).map(DbReferenceResolver::match)
                    .orElseThrow(() -> new ValueException("UNKNOWN_INSTRUMENT", "Mapped instrument #" + m.getTargetId() + " no longer exists"));
        }
        if (ref.isin() != null) {
            InstrumentMatch byIsin = pick(usable(instruments.findByIsin(ref.isin())), ref, "ISIN " + ref.isin());
            if (byIsin != null) return byIsin;
        }
        if (ref.schemeCode() != null) {
            Optional<Instrument> i = instruments.findBySchemeCode(ref.schemeCode());
            if (i.isPresent()) return match(i.get());
        }
        if (ref.symbol() != null) {
            if (ref.exchange() != null) {
                Optional<Instrument> i = instruments.findBySymbolAndExchange(ref.symbol(), ref.exchange());
                if (i.isPresent()) return match(i.get());
            } else {
                InstrumentMatch bySymbol = pick(usable(instruments.findBySymbol(ref.symbol())), ref, "symbol " + ref.symbol());
                if (bySymbol != null) return bySymbol;
            }
        }
        if (ref.name() != null) {
            InstrumentMatch byName = pick(usable(instruments.findByNameIgnoreCase(ref.name())), ref, "name '" + ref.name() + "'");
            if (byName != null) return byName;
        }
        throw new ValueException("UNKNOWN_INSTRUMENT", "'" + ref.display() + "' is not in the instrument list. Add it under Instruments or map it, then re-validate.");
    }

    /** One candidate → it; several → narrow by exchange (row, then default); still several → ambiguous. */
    private InstrumentMatch pick(List<Instrument> candidates, InstrumentRef ref, String what) {
        if (candidates.isEmpty()) return null;
        if (candidates.size() == 1) return match(candidates.getFirst());
        for (String ex : new String[]{ref.exchange(), defaultExchange}) {
            if (ex == null) continue;
            List<Instrument> narrowed = candidates.stream().filter(i -> ex.equalsIgnoreCase(i.getExchange())).toList();
            if (narrowed.size() == 1) return match(narrowed.getFirst());
        }
        throw new ValueException("AMBIGUOUS_INSTRUMENT", "More than one instrument matches " + what
                + ". Add an exchange column, set a default exchange, or map it to the right instrument.");
    }

    private static InstrumentMatch match(Instrument i) {
        String label = i.getSymbol() != null ? i.getSymbol() + " – " + i.getName() : i.getName();
        return new InstrumentMatch(i.getId(), label, i.getAssetType(), i.getCurrency());
    }

    @Override
    public TransactionType mappedType(String rawType) {
        ImportMapping m = mappings.get(mapKey(ImportMapping.Type.TRANSACTION_TYPE, rawType));
        if (m == null || m.getTargetValue() == null) return null;
        try {
            return TransactionType.valueOf(m.getTargetValue());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
