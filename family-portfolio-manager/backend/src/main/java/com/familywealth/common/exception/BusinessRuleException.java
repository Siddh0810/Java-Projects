package com.familywealth.common.exception;

import org.springframework.http.HttpStatus;

/** A request that is well-formed but violates a financial or domain rule. */
public class BusinessRuleException extends ApiException {
    public BusinessRuleException(String code, String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }
}
