package com.cloudrescue.remediation;

public class StaleFencingTokenException extends RuntimeException {

    public StaleFencingTokenException(String message) {
        super(message);
    }
}