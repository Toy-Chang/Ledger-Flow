package com.ledgerflow.common.api;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Error catalogue shared by all LedgerFlow services. Codes 1xxx-5000 are inherited from CoreLedger unchanged.
 */
@Getter
public enum ErrorCode {
    USER_NOT_FOUND(1001, "user not found", HttpStatus.NOT_FOUND),
    USERNAME_ALREADY_EXISTS(1002, "username already exists", HttpStatus.CONFLICT),
    INVALID_CREDENTIALS(1003, "invalid credentials", HttpStatus.UNAUTHORIZED),
    ACCOUNT_NOT_FOUND(2001, "account not found", HttpStatus.NOT_FOUND),
    ACCOUNT_DISABLED(2002, "account disabled", HttpStatus.BAD_REQUEST),
    INSUFFICIENT_BALANCE(2003, "insufficient balance", HttpStatus.BAD_REQUEST),
    SAME_ACCOUNT_TRANSFER(2004, "source and target account must differ", HttpStatus.BAD_REQUEST),
    ACCOUNT_NOT_OWNED(2005, "source account does not belong to initiator", HttpStatus.FORBIDDEN),
    DUPLICATE_REQUEST(3001, "duplicate request", HttpStatus.CONFLICT),
    OPTIMISTIC_LOCK_CONFLICT(3002, "account balance was modified concurrently", HttpStatus.CONFLICT),
    STATE_CONFLICT(3003, "resource state conflict", HttpStatus.CONFLICT),
    UNAUTHORIZED(4001, "unauthorized", HttpStatus.UNAUTHORIZED),
    FORBIDDEN(4003, "forbidden", HttpStatus.FORBIDDEN),
    INVALID_PARAMETER(4004, "invalid parameter", HttpStatus.BAD_REQUEST),
    RESOURCE_NOT_FOUND(4005, "resource not found", HttpStatus.NOT_FOUND),
    INTERNAL_ERROR(5000, "internal error", HttpStatus.INTERNAL_SERVER_ERROR),
    DEPENDENCY_UNAVAILABLE(5003, "dependency service unavailable", HttpStatus.SERVICE_UNAVAILABLE),
    TRANSFER_NOT_FOUND(6001, "transfer not found", HttpStatus.NOT_FOUND),
    IDEMPOTENCY_KEY_REUSED(6002, "requestId already used with different parameters", HttpStatus.CONFLICT),
    ILLEGAL_STATE_TRANSITION(6003, "illegal transfer state transition", HttpStatus.CONFLICT),
    REVERSAL_NOT_ALLOWED(6004, "posting cannot be reversed in its current state", HttpStatus.CONFLICT),
    POSTING_NOT_FOUND(6005, "posting not found", HttpStatus.NOT_FOUND),
    DISCREPANCY_NOT_FOUND(7001, "discrepancy not found", HttpStatus.NOT_FOUND),
    DISCREPANCY_ALREADY_HANDLED(7002, "discrepancy already handled", HttpStatus.CONFLICT),
    RECON_ACTION_NOT_ALLOWED(7003, "action not allowed for this discrepancy", HttpStatus.CONFLICT),
    RECON_IN_PROGRESS(7004, "reconciliation for this date is already running", HttpStatus.CONFLICT);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;

    ErrorCode(int code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }
}
