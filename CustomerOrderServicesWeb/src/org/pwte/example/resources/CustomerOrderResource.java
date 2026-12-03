package org.pwte.example.resources;

import java.math.BigDecimal;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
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
import org.pwte.example.exception.InvalidOrderException;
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
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (IllegalArgumentException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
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
	
	@DELETE
	@Path("/OpenOrder/LineItem/{productId}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response removeLineItem(@PathParam(value="productId") int productId, @QueryParam("quantity") Long quantity, @Context HttpHeaders headers)
	{
		try {
			if (quantity != null && quantity <= 0) {
				throw new WebApplicationException(Status.BAD_REQUEST);
			}
			List<String> matchHeaders = headers.getRequestHeader("If-Match");
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				Order openOrder;
				if (quantity == null) {
					openOrder = customerOrderServices.removeLineItem(productId, new Long(matchHeaders.get(0)));
				} else {
					openOrder = customerOrderServices.removeLineItem(productId, new Long(matchHeaders.get(0)), quantity);
				}
				return Response.ok(openOrder).header("ETag", openOrder.getVersion()).build();
			}
			else
			{
				return Response.status(Status.PRECONDITION_FAILED).build();
			}
		}
		catch (WebApplicationException e) {
			throw e;
		}
		catch (CustomerDoesNotExistException e) {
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

	public Response removeLineItem(int productId, HttpHeaders headers)
	{
		return removeLineItem(productId, null, headers);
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
		catch (WebApplicationException e) {
			throw e;
		}
		catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		}
		catch (InvalidOrderException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
		catch (OrderModifiedException e) {
			throw new WebApplicationException(Status.PRECONDITION_FAILED);
		}
		catch (Exception e) {
			throw new WebApplicationException(e);
		}
	}
	
	@GET
	@Path("/Orders")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderHistory(@QueryParam("status") String status,
									@QueryParam("minTotal") String minTotalStr,
									@QueryParam("since") String sinceStr,
									@Context HttpHeaders headers)
	{
		try {
			Order.Status filterStatus = null;
			if (status != null) {
				String statusUpper = status.toUpperCase();
				if (statusUpper.equals("OPEN") || statusUpper.equals("SUBMITTED") || statusUpper.equals("SHIPPED") || statusUpper.equals("CLOSED")) {
					filterStatus = Order.Status.valueOf(statusUpper);
				} else {
					throw new WebApplicationException(Response.Status.BAD_REQUEST);
				}
			}
			BigDecimal minTotal = null;
			if (minTotalStr != null) {
				try {
					minTotal = new BigDecimal(minTotalStr);
				} catch (NumberFormatException e) {
					throw new WebApplicationException(Response.Status.BAD_REQUEST);
				}
			}
			Date since = null;
			if (sinceStr != null) {
				try {
					SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
					dateFormat.setLenient(false);
					since = dateFormat.parse(sinceStr);
				} catch (Exception e) {
					throw new WebApplicationException(Response.Status.BAD_REQUEST);
				}
			}

			Date lastModified = customerOrderServices.getOrderHistoryLastUpdatedTime();
			List<String> matchHeaders = headers.getRequestHeader("If-Modified-Since");
			
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
				Date headerDate = dateFormat.parse(matchHeaders.get(0));
				if(headerDate.getTime() < lastModified.getTime())
				{
					Set<Order> orders = customerOrderServices.loadCustomerHistory();
					Set<Order> filteredOrders = filterOrders(orders, filterStatus, minTotal, since);
					return Response.ok(filteredOrders).lastModified(lastModified).build();
				}
				else
				{
					return Response.notModified().build();
				}
			}
			else
			{
				Set<Order> orders = customerOrderServices.loadCustomerHistory();
				Set<Order> filteredOrders = filterOrders(orders, filterStatus, minTotal, since);
				return Response.ok(filteredOrders).lastModified(lastModified).build();
			}
			
		} catch (WebApplicationException e) {
			throw e;
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
	}

	private Set<Order> filterOrders(Set<Order> orders, Order.Status filterStatus, BigDecimal minTotal, Date since) {
		if (filterStatus == null && minTotal == null && since == null) {
			return orders;
		}
		Set<Order> filtered = new java.util.HashSet<Order>();
		for (Order order : orders) {
			if (filterStatus != null && order.getStatus() != filterStatus) {
				continue;
			}
			if (minTotal != null) {
				if (order.getTotal() == null || order.getTotal().compareTo(minTotal) < 0) {
					continue;
				}
			}
			if (since != null) {
				if (order.getSubmittedTime() == null || order.getSubmittedTime().getTime() < since.getTime()) {
					continue;
				}
			}
			filtered.add(order);
		}
		return filtered;
	}

	@GET
	@Path("/Orders/{orderId}/Summary")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderSummary(@PathParam("orderId") int orderId)
	{
		try {
			AbstractCustomer customer = customerOrderServices.loadCustomer();
			Order targetOrder = null;
			if (customer.getOpenOrder() != null && customer.getOpenOrder().getOrderId() == orderId) {
				targetOrder = customer.getOpenOrder();
			} else if (customer.getOrders() != null) {
				for (Order order : customer.getOrders()) {
					if (order.getOrderId() == orderId) {
						targetOrder = order;
						break;
					}
				}
			}
			if (targetOrder == null) {
				throw new WebApplicationException(Response.Status.NOT_FOUND);
			}

			JSONObject summary = new JSONObject();
			summary.put("orderId", targetOrder.getOrderId());
			summary.put("status", targetOrder.getStatus() != null ? targetOrder.getStatus().name() : null);
			summary.put("total", targetOrder.getTotal());

			if (targetOrder.getSubmittedTime() != null) {
				SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
				summary.put("submittedTime", dateFormat.format(targetOrder.getSubmittedTime()));
			} else {
				summary.put("submittedTime", null);
			}

			long itemCount = 0;
			int lineCount = 0;
			List<LineItem> sortedLines = new ArrayList<LineItem>();
			if (targetOrder.getLineitems() != null) {
				lineCount = targetOrder.getLineitems().size();
				sortedLines.addAll(targetOrder.getLineitems());
				for (LineItem li : targetOrder.getLineitems()) {
					itemCount += li.getQuantity();
				}
			}
			summary.put("lineCount", lineCount);
			summary.put("itemCount", itemCount);

			JSONObject customerJson = new JSONObject();
			customerJson.put("name", customer.getName());
			if (customer.getAddress() != null) {
				customerJson.put("city", customer.getAddress().getCity());
				customerJson.put("country", customer.getAddress().getCountry());
			}
			summary.put("customer", customerJson);

			Collections.sort(sortedLines, new Comparator<LineItem>() {
				public int compare(LineItem o1, LineItem o2) {
					return Integer.valueOf(o1.getProductId()).compareTo(Integer.valueOf(o2.getProductId()));
				}
			});

			JSONArray linesJson = new JSONArray();
			for (LineItem li : sortedLines) {
				JSONObject lineJson = new JSONObject();
				lineJson.put("productId", li.getProductId());
				lineJson.put("name", li.getProduct() != null ? li.getProduct().getName() : null);
				lineJson.put("quantity", li.getQuantity());
				lineJson.put("unitPrice", li.getProduct() != null ? li.getProduct().getPrice() : null);
				lineJson.put("amount", li.getAmount());
				linesJson.add(lineJson);
			}
			summary.put("lines", linesJson);

			return Response.ok(summary).build();
		} catch (WebApplicationException e) {
			throw e;
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Response.Status.NOT_FOUND);
		} catch (GeneralPersistenceException e) {
			throw new WebApplicationException(e);
		} catch (Exception e) {
			throw new WebApplicationException(e);
		}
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
			
			JSONObject name = new JSONObject();
			name.put("name", "name");
			name.put("label", "Name");
			name.put("type", "string");
			name.put("readonly", "true");
			groups.add(name);
			
			if(customer instanceof BusinessCustomer)
			{
				data.put("type","business");
				data.put("label","Business Customer");
				
				JSONObject desc = new JSONObject();
				desc.put("name", "description");
				desc.put("label", "Description");
				desc.put("type", "text");
				groups.add(desc);
				
				JSONObject bp = new JSONObject();
				bp.put("name", "businessPartner");
				bp.put("label", "Business Partner");
				bp.put("type", "string");
				bp.put("readonly", "true");
				groups.add(bp);
				
				JSONObject vd = new JSONObject();
				vd.put("name", "volumeDiscount");
				vd.put("label", "Volume Discount");
				vd.put("type", "string");
				vd.put("readonly", "true");
				groups.add(vd);
				
			}
			else
			{
				data.put("type","residential");
				data.put("label","Residential Customer");
				
				JSONObject freq = new JSONObject();
				freq.put("name", "frequentCustomer");
				freq.put("label", "Frequent Customer");
				freq.put("type", "string");
				freq.put("readonly", "true");
				groups.add(freq);
				
				JSONObject hs = new JSONObject();
				hs.put("name", "householdSize");
				hs.put("label", "Household Size");
				hs.put("type", "number");
				hs.put("constraints", "{min:1,max:10,places:0}");
				hs.put("required", "true");
				groups.add(hs);
				
			}
			addTextField(groups, "addressLine1", "Address Line 1", true);
			addTextField(groups, "addressLine2", "Address Line 2", false);
			addTextField(groups, "city", "City", true);
			addTextField(groups, "state", "State", false);
			addTextField(groups, "country", "Country", true);
			addTextField(groups, "zip", "Zip", true);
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
	
	private void addTextField(JSONArray groups, String name, String label, boolean required)
	{
		JSONObject field = new JSONObject();
		field.put("name", name);
		field.put("label", label);
		field.put("type", "text");
		if(required) field.put("required", "true");
		groups.add(field);
	}
	
	@POST
	@Path("/Info")
	@Consumes(MediaType.APPLICATION_JSON)
	public Response updateInfo(HashMap<String, Object> info)
	{
		try {
			customerOrderServices.updateInfo(info);
			return Response.noContent().build();
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (IllegalArgumentException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
		
	}

}
