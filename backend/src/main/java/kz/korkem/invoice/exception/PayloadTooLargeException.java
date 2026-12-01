package kz.korkem.invoice.exception;

import org.springframework.http.HttpStatus;

/** 413: the request body is larger than the endpoint accepts. */
public class PayloadTooLargeException extends ApiException {

    public PayloadTooLargeException() {
        super(HttpStatus.CONTENT_TOO_LARGE, "error.payloadTooLarge");
    }
}
