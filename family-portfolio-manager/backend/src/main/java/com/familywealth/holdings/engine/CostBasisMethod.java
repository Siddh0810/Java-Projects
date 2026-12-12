package com.familywealth.holdings.engine;

/**
 * Lot-matching methodology for disposals. FIFO is required for Indian capital-gains reporting of
 * listed equity and mutual fund units and is the only method implemented. The enum exists so
 * additional methods (e.g. specific identification for foreign holdings) can be added without
 * changing callers; unsupported methods are rejected explicitly rather than silently falling back.
 */
public enum CostBasisMethod {
    FIFO
}
