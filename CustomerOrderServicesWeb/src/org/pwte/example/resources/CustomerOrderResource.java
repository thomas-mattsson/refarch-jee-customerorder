package org.pwte.example.resources;

import java.math.BigDecimal;
import java.net.URI;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import javax.ejb.TransactionAttribute;
import javax.ejb.TransactionAttributeType;
import javax.naming.InitialContext;
import javax.naming.NamingException;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;

import org.pwte.example.domain.AbstractCustomer;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.BusinessCustomer;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
import org.pwte.example.exception.CustomerDoesNotExistException;
import org.pwte.example.exception.GeneralPersistenceException;
import org.pwte.example.exception.InvalidQuantityException;
import org.pwte.example.exception.OrderModifiedException;
import org.pwte.example.exception.ProductDoesNotExistException;
import org.pwte.example.service.CustomerOrderServices;

import com.ibm.json.java.JSONArray;
import com.ibm.json.java.JSONObject;

@Path("/Customer")
@TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
public class CustomerOrderResource {
	CustomerOrderServices customerOrderServices = null;
	
	public CustomerOrderResource() 
	{
		try {
			InitialContext ctx = new InitialContext();
			customerOrderServices = (CustomerOrderServices) ctx.lookup("ejblocal:org.pwte.example.service.CustomerOrderServices");
		} catch (NamingException e) {
			e.printStackTrace();
		} 
	}

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	public Response getCustomer()
	{
		try {
			AbstractCustomer customer = customerOrderServices.loadCustomer();
			Order order = customer.getOpenOrder();
			if(order != null)
			{
				return Response.ok(customer).header("ETag", order.getVersion()).build();
			}
			return Response.ok(customer).build();
		} catch (CustomerDoesNotExistException e) {
			e.printStackTrace(System.out);
			throw new WebApplicationException(Response.Status.NOT_FOUND);
		} catch (GeneralPersistenceException e) {
			e.printStackTrace(System.out);
			throw new WebApplicationException(e);
		}
		
	}
	
	@PUT
	@Path("/Address")
	@Consumes(MediaType.APPLICATION_JSON)
	public Response updateAddress(Address address)
	{
		try {
			customerOrderServices.updateAddress(address);
			return Response.noContent().build();
		} catch (Exception e) {
			throw updateFailure(e);
		}
	}

	private WebApplicationException updateFailure(Exception e)
	{
		if (e instanceof CustomerDoesNotExistException) return new WebApplicationException(Status.NOT_FOUND);
		if (e instanceof IllegalArgumentException) return new WebApplicationException(Status.BAD_REQUEST);
		return new WebApplicationException();
	}
	
	@POST
	@Path("/OpenOrder/LineItem")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response addLineItem(LineItem lineItem,@Context HttpHeaders headers)
	{
		
		try {
			List<String> matchHeaders = headers.getRequestHeader("If-Match");
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				
				lineItem.setVersion(new Long(matchHeaders.get(0)));
			}
			Order openOrder = customerOrderServices.addLineItem(lineItem);
			System.out.println("Open Order -> " + openOrder.getVersion());
			return Response.ok(openOrder).header("ETag", openOrder.getVersion()).location(new URI("Customer")).build();
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (ProductDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (InvalidQuantityException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		} catch (OrderModifiedException e) {
			throw new WebApplicationException(Status.PRECONDITION_FAILED);
		} 
		catch (Exception e) {
			throw new WebApplicationException(e);
		}
		
	}
	
	private WebApplicationException orderFailure(Exception e)
	{
		if (e instanceof CustomerDoesNotExistException || e instanceof ProductDoesNotExistException)
			return new WebApplicationException(Status.NOT_FOUND);
		if (e instanceof InvalidQuantityException) return new WebApplicationException(Status.BAD_REQUEST);
		if (e instanceof OrderModifiedException) return new WebApplicationException(Status.PRECONDITION_FAILED);
		return new WebApplicationException(e);
	}

	private static Long parseQuantity(String param)
	{
		if (param == null) return null;
		try {
			long quantity = Long.parseLong(param.trim());
			if (quantity > 0) return quantity;
		} catch (NumberFormatException e) {
			// answered with 400 below
		}
		throw new WebApplicationException(Status.BAD_REQUEST);
	}

	public Response removeLineItem(int productId, HttpHeaders headers)
	{
		return removeLineItem(productId, headers, null);
	}

	@DELETE
	@Path("/OpenOrder/LineItem/{productId}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response removeLineItem(@PathParam(value="productId") int productId,@Context HttpHeaders headers,
			@QueryParam("quantity") String quantityParam)
	{
		Long quantity = parseQuantity(quantityParam);
		try {
			List<String> matchHeaders = headers.getRequestHeader("If-Match");
			if (matchHeaders == null || matchHeaders.isEmpty()) return Response.status(Status.PRECONDITION_FAILED).build();
			Long version = new Long(matchHeaders.get(0));
			Order openOrder = quantity == null ? customerOrderServices.removeLineItem(productId, version)
					: customerOrderServices.removeLineItem(productId, version, quantity);
			return Response.ok(openOrder).header("ETag", openOrder.getVersion()).build();
		} catch (Exception e) {
			throw orderFailure(e);
		}
	}
	
	@POST
	@Path("/OpenOrder")
	public Response submitOrder(@Context HttpHeaders headers)
	{
		try
		{
			List<String> matchHeaders = headers.getRequestHeader("If-Match");
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				customerOrderServices.submit(new Long(matchHeaders.get(0)));
				return Response.noContent().build();
			}
			else
			{
				return Response.status(Status.PRECONDITION_FAILED).build();
			}
		}
		catch (Exception e) {
			throw orderFailure(e);
		}
	}
	
	@GET
	@Path("/Orders")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderHistory(@Context HttpHeaders headers,
			@QueryParam("status") String statusParam,
			@QueryParam("minTotal") String minTotalParam,
			@QueryParam("since") String sinceParam)
	{
		try {
			Date lastModified = customerOrderServices.getOrderHistoryLastUpdatedTime();
			List<String> matchHeaders = headers.getRequestHeader("If-Modified-Since");

			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
				Date headerDate = dateFormat.parse(matchHeaders.get(0));
				if(headerDate.getTime() < lastModified.getTime())
				{
					Set<Order> orders = filterOrders(customerOrderServices.loadCustomerHistory(),
							statusParam, minTotalParam, sinceParam);
					return Response.ok(orders).lastModified(lastModified).build();
				}
				else
				{
					return Response.notModified().build();
				}
			}
			else
			{
				Set<Order> orders = filterOrders(customerOrderServices.loadCustomerHistory(),
						statusParam, minTotalParam, sinceParam);
				return Response.ok(orders).lastModified(lastModified).build();
			}

		} catch (WebApplicationException e) {
			throw e;
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
	}

	private static Order.Status parseStatusFilter(String param) {
		if (param == null) return null;
		try {
			return Order.Status.valueOf(param.toUpperCase());
		} catch (IllegalArgumentException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static BigDecimal parseMinTotal(String param) {
		if (param == null) return null;
		try {
			return new BigDecimal(param);
		} catch (NumberFormatException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static Date parseSinceDate(String param) {
		if (param == null) return null;
		try {
			return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").parse(param);
		} catch (ParseException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static boolean orderMatches(Order o, Order.Status status, BigDecimal minTotal, Date since) {
		if (status != null && status != o.getStatus()) return false;
		if (minTotal != null && (o.getTotal() == null || o.getTotal().compareTo(minTotal) < 0)) return false;
		if (since != null && (o.getSubmittedTime() == null || o.getSubmittedTime().before(since))) return false;
		return true;
	}

	private Set<Order> filterOrders(Set<Order> orders, String statusParam,
			String minTotalParam, String sinceParam) {
		Order.Status status = parseStatusFilter(statusParam);
		BigDecimal minTotal = parseMinTotal(minTotalParam);
		Date since = parseSinceDate(sinceParam);
		if (status == null && minTotal == null && since == null) return orders;
		Set<Order> result = new HashSet<Order>();
		for (Order o : orders) {
			if (orderMatches(o, status, minTotal, since)) result.add(o);
		}
		return result;
	}

	@GET
	@Produces(MediaType.APPLICATION_JSON)
	@Path("/TypeForm")
	public Response getCustomerFormMeta()
	{
		try
		{
			AbstractCustomer customer = customerOrderServices.loadCustomer();
			JSONObject data = new JSONObject();
			JSONArray groups = new JSONArray();
			
			groups.add(formField("name", "Name", "string", "readonly"));
			
			if(customer instanceof BusinessCustomer)
			{
				data.put("type","business");
				data.put("label","Business Customer");
				groups.add(formField("description", "Description", "text", null));
				groups.add(formField("businessPartner", "Business Partner", "string", "readonly"));
				groups.add(formField("volumeDiscount", "Volume Discount", "string", "readonly"));
			}
			else
			{
				data.put("type","residential");
				data.put("label","Residential Customer");
				groups.add(formField("frequentCustomer", "Frequent Customer", "string", "readonly"));
				JSONObject hs = formField("householdSize", "Household Size", "number", "required");
				hs.put("constraints", "{min:1,max:10,places:0}");
				groups.add(hs);
			}
			addAddressFields(groups);
			data.put("formData",groups);
			return Response.ok(data).build();
		}
		catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Response.Status.NOT_FOUND);
		}
		catch (GeneralPersistenceException e) {
			throw new WebApplicationException(e);
		}
	}

	private static JSONObject formField(String name, String label, String type, String flag)
	{
		JSONObject field = new JSONObject();
		field.put("name", name);
		field.put("label", label);
		field.put("type", type);
		if(flag != null) field.put(flag, "true");
		return field;
	}

	private static void addAddressFields(JSONArray groups)
	{
		groups.add(formField("addressLine1", "Address Line 1", "text", "required"));
		groups.add(formField("addressLine2", "Address Line 2", "text", null));
		groups.add(formField("city", "City", "text", "required"));
		groups.add(formField("state", "State", "text", null));
		groups.add(formField("country", "Country", "text", "required"));
		groups.add(formField("zip", "Zip", "text", "required"));
	}
	
	@POST
	@Path("/Info")
	@Consumes(MediaType.APPLICATION_JSON)
	public Response updateInfo(HashMap<String, Object> info)
	{
		try {
			customerOrderServices.updateInfo(info);
			return Response.noContent().build();
		} catch (Exception e) {
			throw updateFailure(e);
		}
		
	}

	@GET
	@Path("/Orders/{orderId}/Summary")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderSummary(@PathParam("orderId") int orderId) {
		try {
			AbstractCustomer customer = customerOrderServices.loadCustomer();
			if (customer == null) throw new WebApplicationException(Status.NOT_FOUND);
			Order order = findCustomerOrder(customer, orderId);
			if (order == null) throw new WebApplicationException(Status.NOT_FOUND);
			return Response.ok(buildOrderSummary(customer, order)).build();
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (GeneralPersistenceException e) {
			throw new WebApplicationException(e);
		}
	}

	private static Order findCustomerOrder(AbstractCustomer customer, int orderId) {
		if (customer.getOpenOrder() != null && customer.getOpenOrder().getOrderId() == orderId) {
			return customer.getOpenOrder();
		}
		if (customer.getOrders() != null) {
			for (Order order : customer.getOrders()) {
				if (order.getOrderId() == orderId) return order;
			}
		}
		return null;
	}

	private static JSONObject buildOrderSummary(AbstractCustomer customer, Order order) {
		JSONObject summary = new JSONObject();
		summary.put("orderId", order.getOrderId());
		summary.put("status", order.getStatus() == null ? null : order.getStatus().name());
		summary.put("total", order.getTotal());
		Date submitted = order.getSubmittedTime();
		summary.put("submittedTime", submitted == null ? null : new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(submitted));
		summary.put("customer", buildCustomerSummary(customer));
		populateLinesSummary(summary, order);
		return summary;
	}

	private static JSONObject buildCustomerSummary(AbstractCustomer customer) {
		JSONObject json = new JSONObject();
		json.put("name", customer.getName());
		Address address = customer.getAddress();
		if (address != null) {
			json.put("city", address.getCity());
			json.put("country", address.getCountry());
		}
		return json;
	}

	private static void populateLinesSummary(JSONObject summary, Order order) {
		List<LineItem> items = new ArrayList<LineItem>();
		if (order.getLineitems() != null) items.addAll(order.getLineitems());
		Collections.sort(items, new Comparator<LineItem>() {
			public int compare(LineItem a, LineItem b) {
				return Integer.compare(a.getProductId(), b.getProductId());
			}
		});
		JSONArray lines = new JSONArray();
		long itemCount = 0;
		for (LineItem li : items) {
			JSONObject line = new JSONObject();
			line.put("productId", li.getProductId());
			line.put("name", li.getProduct() == null ? null : li.getProduct().getName());
			line.put("quantity", li.getQuantity());
			line.put("unitPrice", li.getProduct() == null ? null : li.getProduct().getPrice());
			line.put("amount", li.getAmount());
			lines.add(line);
			itemCount += li.getQuantity();
		}
		summary.put("lineCount", items.size());
		summary.put("itemCount", itemCount);
		summary.put("lines", lines);
	}

}
