package com.familywealth.analytics.service;

import com.familywealth.config.AppProperties;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * Benchmark indices, represented by NSE-listed index ETFs (e.g. NIFTYBEES for Nifty 50). The ETF's
 * closing price tracks the index after the fund's small expense ratio, and is priced by the same NSE
 * daily files as any holding. Instruments are created on first use; their history is loaded with the
 * rest of the price history.
 */
@Service
public class BenchmarkService {
    private final List<AppProperties.Benchmark> configured;
    private final InstrumentRepository instruments;
    private final TransactionTemplate tx;

    public BenchmarkService(AppProperties props, InstrumentRepository instruments, PlatformTransactionManager txManager) {
        AppProperties.Analytics a = props.analytics() != null ? props.analytics() : new AppProperties.Analytics(null);
        this.configured = a.benchmarks();
        this.instruments = instruments;
        this.tx = new TransactionTemplate(txManager);
        // own transaction: callers are often read-only (analytics), and creating the records must not depend on them
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record Benchmark(String symbol, String name, Instrument instrument) {}

    /** The configured benchmarks, creating their instrument records if needed. */
    public List<Benchmark> benchmarks() {
        return tx.execute(s -> {
            List<Benchmark> out = new ArrayList<>();
            for (AppProperties.Benchmark b : configured) {
                Instrument i = instruments.findBySymbolAndExchange(b.symbol(), "NSE").orElseGet(() -> {
                    Instrument n = new Instrument();
                    n.setAssetType(AssetType.ETF);
                    n.setName(b.name() + " index ETF (" + b.symbol() + ", benchmark)");
                    n.setSymbol(b.symbol());
                    n.setExchange("NSE");
                    n.setCurrency("INR");
                    return instruments.save(n);
                });
                out.add(new Benchmark(b.symbol(), b.name(), i));
            }
            return out;
        });
    }

    public List<Long> instrumentIds() {
        return benchmarks().stream().map(b -> b.instrument().getId()).toList();
    }
}
