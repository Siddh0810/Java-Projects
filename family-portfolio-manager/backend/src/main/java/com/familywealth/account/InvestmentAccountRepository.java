package com.familywealth.account;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InvestmentAccountRepository extends JpaRepository<InvestmentAccount, Long> {
    List<InvestmentAccount> findByDeletedAtIsNullOrderByNameAsc();
}
