package org.pwte.example.resources;

import java.math.BigDecimal;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response.Status;

import org.pwte.example.domain.Order;

/**
 * Optional filters of the order history: status, minimum total and earliest submit time. All given filters must match.
 */
class OrderHistoryFilter {

	private static final String DATE_FORMAT = "yyyy-MM-dd HH:mm:ss.SSS";

	private final Order.Status status;
	private final BigDecimal minTotal;
	private final Date since;

	private OrderHistoryFilter(Order.Status status, BigDecimal minTotal, Date since) {
		this.status = status;
		this.minTotal = minTotal;
		this.since = since;
	}

	/** Reads the raw query parameters (each may be null); an unreadable value is answered with 400. */
	static OrderHistoryFilter of(String status, String minTotal, String since) {
		try {
			return new OrderHistoryFilter(
					status == null ? null : Order.Status.valueOf(status.toUpperCase(Locale.ROOT)),
					minTotal == null ? null : new BigDecimal(minTotal),
					since == null ? null : parseDate(since));
		} catch (IllegalArgumentException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static Date parseDate(String text) {
		ParsePosition position = new ParsePosition(0);
		Date date = new SimpleDateFormat(DATE_FORMAT).parse(text, position);
		if (date == null || position.getIndex() != text.length()) {
			throw new IllegalArgumentException(text);
		}
		return date;
	}

	/** Returns the given orders itself when no filter is set, otherwise the matching orders. */
	Set<Order> apply(Set<Order> orders) {
		if (status == null && minTotal == null && since == null) {
			return orders;
		}
		Set<Order> result = new LinkedHashSet<Order>();
		for (Order order : orders) {
			if (matches(order)) {
				result.add(order);
			}
		}
		return result;
	}

	private boolean matches(Order order) {
		return (status == null || status == order.getStatus())
				&& (minTotal == null || (order.getTotal() != null && order.getTotal().compareTo(minTotal) >= 0))
				&& (since == null || (order.getSubmittedTime() != null && !order.getSubmittedTime().before(since)));
	}
}
