package org.pwte.example.resources;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.MultivaluedMap;
import javax.ws.rs.core.Response.Status;
import javax.ws.rs.core.UriInfo;

import org.pwte.example.domain.Order;

public class OrderFilter {

	public static Set<Order> filter(Set<Order> orders, UriInfo uriInfo) {
		if (uriInfo == null) {
			return orders;
		}
		MultivaluedMap<String, String> queryParams = uriInfo.getQueryParameters();
		if (queryParams == null) {
			return orders;
		}
		return filter(orders, queryParams.getFirst("status"), queryParams.getFirst("minTotal"), queryParams.getFirst("since"));
	}

	public static Set<Order> filter(Set<Order> orders, String statusStr, String minTotalStr, String sinceStr) {
		if (statusStr == null && minTotalStr == null && sinceStr == null) {
			return orders;
		}
		Order.Status status = parseStatus(statusStr);
		BigDecimal minTotal = parseMinTotal(minTotalStr);
		Date since = parseSince(sinceStr);
		Set<Order> result = new HashSet<Order>();
		if (orders != null) {
			for (Order order : orders) {
				if (matches(order, status, minTotal, since)) {
					result.add(order);
				}
			}
		}
		return result;
	}

	private static Order.Status parseStatus(String status) {
		if (status == null) {
			return null;
		}
		try {
			return Order.Status.valueOf(status.toUpperCase());
		} catch (IllegalArgumentException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static BigDecimal parseMinTotal(String minTotal) {
		if (minTotal == null) {
			return null;
		}
		try {
			return new BigDecimal(minTotal);
		} catch (NumberFormatException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static Date parseSince(String since) {
		if (since == null) {
			return null;
		}
		try {
			SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
			return dateFormat.parse(since);
		} catch (Exception e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static boolean matches(Order order, Order.Status status, BigDecimal minTotal, Date since) {
		return matchesStatus(order, status) && matchesMinTotal(order, minTotal) && matchesSince(order, since);
	}

	private static boolean matchesStatus(Order order, Order.Status status) {
		return status == null || order.getStatus() == status;
	}

	private static boolean matchesMinTotal(Order order, BigDecimal minTotal) {
		return minTotal == null || (order.getTotal() != null && order.getTotal().compareTo(minTotal) >= 0);
	}

	private static boolean matchesSince(Order order, Date since) {
		return since == null || (order.getSubmittedTime() != null && !order.getSubmittedTime().before(since));
	}
}
