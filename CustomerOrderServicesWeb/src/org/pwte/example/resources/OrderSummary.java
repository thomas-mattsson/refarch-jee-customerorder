package org.pwte.example.resources;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.pwte.example.domain.AbstractCustomer;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
import org.pwte.example.domain.Product;

import com.ibm.json.java.JSONArray;
import com.ibm.json.java.JSONObject;

/**
 * Builds the JSON summary of one order of a customer. Nothing is modified.
 */
class OrderSummary {

	private static final String DATE_FORMAT = "yyyy-MM-dd HH:mm:ss.SSS";

	private OrderSummary() {
	}

	/** Returns the order of the customer with this id, or null when the customer has no such order. */
	static Order find(AbstractCustomer customer, int orderId) {
		Set<Order> orders = customer.getOrders();
		if (orders != null) {
			for (Order order : orders) {
				if (order.getOrderId() == orderId) {
					return order;
				}
			}
		}
		Order open = customer.getOpenOrder();
		return open != null && open.getOrderId() == orderId ? open : null;
	}

	static JSONObject of(AbstractCustomer customer, Order order) {
		List<LineItem> items = sortedLines(order);
		long itemCount = 0;
		JSONArray lines = new JSONArray();
		for (LineItem item : items) {
			itemCount += item.getQuantity();
			lines.add(line(item));
		}
		JSONObject summary = new JSONObject();
		summary.put("orderId", order.getOrderId());
		summary.put("status", order.getStatus() == null ? null : order.getStatus().name());
		summary.put("total", order.getTotal());
		summary.put("submittedTime", order.getSubmittedTime() == null ? null
				: new SimpleDateFormat(DATE_FORMAT).format(order.getSubmittedTime()));
		summary.put("lineCount", items.size());
		summary.put("itemCount", itemCount);
		summary.put("customer", customer(customer));
		summary.put("lines", lines);
		return summary;
	}

	private static List<LineItem> sortedLines(Order order) {
		List<LineItem> items = new ArrayList<LineItem>();
		if (order.getLineitems() != null) {
			items.addAll(order.getLineitems());
		}
		Collections.sort(items, new Comparator<LineItem>() {
			public int compare(LineItem a, LineItem b) {
				return Integer.compare(a.getProductId(), b.getProductId());
			}
		});
		return items;
	}

	private static JSONObject customer(AbstractCustomer customer) {
		JSONObject json = new JSONObject();
		json.put("name", customer.getName());
		Address address = customer.getAddress();
		if (address != null) {
			json.put("city", address.getCity());
			json.put("country", address.getCountry());
		}
		return json;
	}

	private static JSONObject line(LineItem item) {
		Product product = item.getProduct();
		JSONObject json = new JSONObject();
		json.put("productId", item.getProductId());
		json.put("name", product == null ? null : product.getName());
		json.put("quantity", item.getQuantity());
		json.put("unitPrice", product == null ? null : product.getPrice());
		json.put("amount", item.getAmount());
		return json;
	}
}
