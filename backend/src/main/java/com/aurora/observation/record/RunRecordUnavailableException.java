package com.aurora.observation.record;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

public class RunRecordUnavailableException extends RuntimeException {
    public RunRecordUnavailableException(Throwable cause) {
        super("The run record database is unavailable.", cause);
    }

    /** True when the database could not be reached, so another attempt in the same request would only wait again. */
    public boolean connectionFailed() {
        return getCause() instanceof DataAccessResourceFailureException
                || getCause() instanceof CannotCreateTransactionException;
    }
}
