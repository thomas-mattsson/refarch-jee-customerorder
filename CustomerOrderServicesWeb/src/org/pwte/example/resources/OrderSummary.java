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

/** Builds the JSON summary of one order of a customer. Reads the entities only. */
public class OrderSummary {

	private OrderSummary() {
	}

	public static JSONObject build(AbstractCustomer customer, Order order) {
		List<LineItem> items = sortedLineItems(order.getLineitems());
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
		summary.put("submittedTime", submittedTime(order));
		summary.put("lineCount", items.size());
		summary.put("itemCount", itemCount);
		summary.put("customer", customer(customer));
		summary.put("lines", lines);
		return summary;
	}

	private static List<LineItem> sortedLineItems(Set<LineItem> lineItems) {
		List<LineItem> items = new ArrayList<LineItem>();
		if (lineItems != null) {
			items.addAll(lineItems);
		}
		Collections.sort(items, new Comparator<LineItem>() {
			public int compare(LineItem a, LineItem b) {
				return Integer.compare(a.getProductId(), b.getProductId());
			}
		});
		return items;
	}

	private static String submittedTime(Order order) {
		if (order.getSubmittedTime() == null) {
			return null;
		}
		return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(order.getSubmittedTime());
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
