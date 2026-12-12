package com.familywealth.transaction.service;

import com.familywealth.common.exception.NotFoundException;
import com.familywealth.common.response.PageResponse;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionStatus;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.dto.TransactionDtos.TransactionView;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TransactionQueryService {
    private final LedgerTransactionRepository repo;
    private final InstrumentRepository instruments;
    private final AccessControlService access;

    public TransactionQueryService(LedgerTransactionRepository repo, InstrumentRepository instruments, AccessControlService access) {
        this.repo = repo;
        this.instruments = instruments;
        this.access = access;
    }

    public record Filter(List<Long> memberIds, Long accountId, Long instrumentId, AssetType assetType, List<TransactionType> types,
                         LocalDate from, LocalDate to, TransactionStatus status, String q) {}

    @Transactional(readOnly = true)
    public PageResponse<TransactionView> search(Filter f, int page, int size) {
        Page<LedgerTransaction> result = repo.findAll(spec(f), com.familywealth.common.response.Paging.of(page, size, 200,
                Sort.by(Sort.Order.desc("tradeDate"), Sort.Order.desc("id"))));
        Map<Long, Instrument> map = instrumentMap(result.getContent());
        return PageResponse.of(result, t -> TransactionMapper.view(t, map));
    }

    /** Unpaged (capped) list for exports. */
    @Transactional(readOnly = true)
    public List<TransactionView> export(Filter f) {
        List<LedgerTransaction> list = repo.findAll(spec(f), PageRequest.of(0, 50_000,
                Sort.by(Sort.Order.asc("tradeDate"), Sort.Order.asc("id")))).getContent();
        Map<Long, Instrument> map = instrumentMap(list);
        return list.stream().map(t -> TransactionMapper.view(t, map)).toList();
    }

    @Transactional(readOnly = true)
    public TransactionView get(Long id) {
        LedgerTransaction t = repo.findById(id).orElseThrow(() -> new NotFoundException("Transaction", id));
        access.assertCanView(t.getFamilyMemberId());
        return TransactionMapper.view(t, instrumentMap(List.of(t)));
    }

    /** The transaction and every earlier version it replaced (audit trail of corrections). */
    @Transactional(readOnly = true)
    public List<TransactionView> history(Long id) {
        LedgerTransaction t = repo.findById(id).orElseThrow(() -> new NotFoundException("Transaction", id));
        access.assertCanView(t.getFamilyMemberId());
        List<LedgerTransaction> chain = repo.findVersionChain(id);
        Map<Long, Instrument> map = instrumentMap(chain);
        return chain.stream().map(x -> TransactionMapper.view(x, map)).toList();
    }

    private Specification<LedgerTransaction> spec(Filter f) {
        Set<Long> scope = access.resolveScope(f.memberIds());
        return (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            p.add(scope.isEmpty() ? cb.disjunction() : root.get("familyMemberId").in(scope));
            p.add(cb.equal(root.get("status"), f.status() == null ? TransactionStatus.ACTIVE : f.status()));
            if (f.accountId() != null) p.add(cb.equal(root.get("accountId"), f.accountId()));
            if (f.instrumentId() != null) p.add(cb.equal(root.get("instrumentId"), f.instrumentId()));
            if (f.assetType() != null) p.add(cb.equal(root.get("assetType"), f.assetType()));
            if (f.types() != null && !f.types().isEmpty()) p.add(root.get("type").in(f.types()));
            if (f.from() != null) p.add(cb.greaterThanOrEqualTo(root.get("tradeDate"), f.from()));
            if (f.to() != null) p.add(cb.lessThanOrEqualTo(root.get("tradeDate"), f.to()));
            if (f.q() != null && !f.q().isBlank()) {
                String like = "%" + f.q().trim().toLowerCase() + "%";
                var sub = query.subquery(Long.class);
                var i = sub.from(Instrument.class);
                sub.select(i.get("id")).where(cb.or(cb.like(cb.lower(i.get("name")), like), cb.like(cb.lower(i.get("symbol")), like)));
                p.add(cb.or(cb.like(cb.lower(root.get("notes")), like), cb.like(cb.lower(root.get("externalReference")), like),
                        root.get("instrumentId").in(sub)));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
    }

    private Map<Long, Instrument> instrumentMap(Collection<LedgerTransaction> list) {
        Set<Long> ids = list.stream().map(LedgerTransaction::getInstrumentId).filter(Objects::nonNull).collect(Collectors.toSet());
        return instruments.findAllById(ids).stream().collect(Collectors.toMap(Instrument::getId, Function.identity()));
    }
}
