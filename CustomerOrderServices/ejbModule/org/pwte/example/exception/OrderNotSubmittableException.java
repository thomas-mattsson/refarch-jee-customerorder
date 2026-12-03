package org.pwte.example.exception;

/**
 * Thrown by submit when the order is rejected for a business reason; the message says why.
 */
public class OrderNotSubmittableException extends Exception {

	private static final long serialVersionUID = 3318230472013386517L;

	public OrderNotSubmittableException(String message) {
		super(message);
	}

}
