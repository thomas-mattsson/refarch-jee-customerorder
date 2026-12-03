package org.pwte.example.exception;

public class InvalidOrderException extends Exception {

	private static final long serialVersionUID = 1L;

	public InvalidOrderException() {
	}

	public InvalidOrderException(String message) {
		super(message);
	}

	public InvalidOrderException(Throwable cause) {
		super(cause);
	}

	public InvalidOrderException(String message, Throwable cause) {
		super(message, cause);
	}

}
