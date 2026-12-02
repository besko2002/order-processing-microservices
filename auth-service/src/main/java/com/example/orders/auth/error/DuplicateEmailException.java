package com.example.orders.auth.error;

/** Registration hit an email that is already taken (comparison is case-insensitive). */
public class DuplicateEmailException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DuplicateEmailException(String email) {
        super("Email is already registered: " + email);
    }
}
