package org.pwte.example.exception;

/**
 * Thrown by submit when a business rule forbids the submission of the open order, for example the minimum order value
 * or a missing customer address. The message says why.
 */
public class OrderNotSubmittableException extends Exception {

	private static final long serialVersionUID = 4021880196548103372L;

	public OrderNotSubmittableException(String message) {
		super(message);
	}

}
