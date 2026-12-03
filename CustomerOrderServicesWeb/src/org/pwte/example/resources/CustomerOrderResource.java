package org.pwte.example.resources;

import java.math.BigDecimal;
import java.net.URI;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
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
import org.pwte.example.exception.OrderNotSubmittableException;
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
			throw new WebApplicationException(e, Status.BAD_REQUEST);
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
	
	public Response removeLineItem(int productId,HttpHeaders headers)
	{
		return removeLineItem(productId, headers, null);
	}
	
	@DELETE
	@Path("/OpenOrder/LineItem/{productId}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response removeLineItem(@PathParam(value="productId") int productId,@Context HttpHeaders headers,
			@QueryParam("quantity") String quantity)
	{
		try {
			List<String> matchHeaders = headers.getRequestHeader("If-Match");
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				Order openOrder;
				if(quantity == null)
				{
					openOrder = customerOrderServices.removeLineItem(productId,new Long(matchHeaders.get(0)));
				}
				else
				{
					long quantityToRemove;
					try {
						quantityToRemove = Long.parseLong(quantity.trim());
					} catch (NumberFormatException e) {
						return Response.status(Status.BAD_REQUEST).build();
					}
					openOrder = customerOrderServices.removeLineItem(productId,new Long(matchHeaders.get(0)),quantityToRemove);
				}
				return Response.ok(openOrder).header("ETag", openOrder.getVersion()).build();
			}
			else
			{
				return Response.status(Status.PRECONDITION_FAILED).build();
			}
		} 
		catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (ProductDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (OrderModifiedException e) {
			throw new WebApplicationException(Status.PRECONDITION_FAILED);
		} catch (InvalidQuantityException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
		catch (Exception e) {
			throw new WebApplicationException(e);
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
		catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} 
		catch (OrderModifiedException e) {
			throw new WebApplicationException(Status.PRECONDITION_FAILED);
		}
		catch (OrderNotSubmittableException e) {
			throw new WebApplicationException(e, Status.BAD_REQUEST);
		}
		catch (Exception e) {
			throw new WebApplicationException(e);
		}
	}
	
	@GET
	@Path("/Orders")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderHistory(@Context HttpHeaders headers,
			@QueryParam("status") String status,
			@QueryParam("minTotal") String minTotal,
			@QueryParam("since") String since)
	{
		try {
			Date lastModified = customerOrderServices.getOrderHistoryLastUpdatedTime();
			List<String> matchHeaders = headers.getRequestHeader("If-Modified-Since");
			
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
				Date headerDate = dateFormat.parse(matchHeaders.get(0));
				if(lastModified != null && headerDate.getTime() >= lastModified.getTime())
				{
					return Response.notModified().build();
				}
			}

			Order.Status statusFilter = null;
			if (status != null) {
				try {
					statusFilter = Order.Status.valueOf(status.toUpperCase());
				} catch (IllegalArgumentException e) {
					return Response.status(Status.BAD_REQUEST).build();
				}
			}

			BigDecimal minTotalFilter = null;
			if (minTotal != null) {
				try {
					minTotalFilter = new BigDecimal(minTotal);
				} catch (Exception e) {
					return Response.status(Status.BAD_REQUEST).build();
				}
			}

			Date sinceFilter = null;
			if (since != null) {
				try {
					SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
					dateFormat.setLenient(false);
					ParsePosition pos = new ParsePosition(0);
					sinceFilter = dateFormat.parse(since, pos);
					if (sinceFilter == null || pos.getIndex() != since.length()) {
						return Response.status(Status.BAD_REQUEST).build();
					}
				} catch (Exception e) {
					return Response.status(Status.BAD_REQUEST).build();
				}
			}

			Set<Order> orders = customerOrderServices.loadCustomerHistory();
			if (statusFilter == null && minTotalFilter == null && sinceFilter == null) {
				return Response.ok(orders).lastModified(lastModified).build();
			}

			Set<Order> filteredOrders = new HashSet<Order>();
			for (Order order : orders) {
				if (statusFilter != null && order.getStatus() != statusFilter) {
					continue;
				}
				if (minTotalFilter != null && (order.getTotal() == null || order.getTotal().compareTo(minTotalFilter) < 0)) {
					continue;
				}
				if (sinceFilter != null && (order.getSubmittedTime() == null || order.getSubmittedTime().getTime() < sinceFilter.getTime())) {
					continue;
				}
				filteredOrders.add(order);
			}

			return Response.ok(filteredOrders).lastModified(lastModified).build();
			
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
	}

	public Response getOrderHistory(HttpHeaders headers)
	{
		return getOrderHistory(headers, null, null, null);
	}

	@GET
	@Path("/Orders/{orderId}/Summary")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderSummary(@PathParam("orderId") int orderId)
	{
		AbstractCustomer customer;
		Order order = null;
		try {
			customer = customerOrderServices.loadCustomer();
			Set<Order> orders = customerOrderServices.loadCustomerHistory();
			if (orders != null) {
				for (Order candidate : orders) {
					if (candidate.getOrderId() == orderId) {
						order = candidate;
						break;
					}
				}
			}
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw new WebApplicationException(e);
		}
		if (customer == null || order == null) {
			throw new WebApplicationException(Status.NOT_FOUND);
		}
		return Response.ok(buildOrderSummary(customer, order)).build();
	}

	private JSONObject buildOrderSummary(AbstractCustomer customer, Order order)
	{
		List<LineItem> items = new ArrayList<LineItem>();
		if (order.getLineitems() != null) {
			items.addAll(order.getLineitems());
		}
		Collections.sort(items, new Comparator<LineItem>() {
			public int compare(LineItem a, LineItem b) {
				return a.getProductId() < b.getProductId() ? -1 : (a.getProductId() == b.getProductId() ? 0 : 1);
			}
		});

		long itemCount = 0;
		JSONArray lines = new JSONArray();
		for (LineItem item : items) {
			itemCount += item.getQuantity();
			JSONObject line = new JSONObject();
			line.put("productId", item.getProductId());
			line.put("name", item.getProduct().getName());
			line.put("quantity", item.getQuantity());
			line.put("unitPrice", item.getProduct().getPrice());
			line.put("amount", item.getAmount());
			lines.add(line);
		}

		JSONObject customerData = new JSONObject();
		customerData.put("name", customer.getName());
		Address address = customer.getAddress();
		if (address != null) {
			customerData.put("city", address.getCity());
			customerData.put("country", address.getCountry());
		}

		JSONObject summary = new JSONObject();
		summary.put("orderId", order.getOrderId());
		summary.put("status", order.getStatus() == null ? null : order.getStatus().name());
		summary.put("total", order.getTotal());
		summary.put("submittedTime", order.getSubmittedTime() == null ? null
				: new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(order.getSubmittedTime()));
		summary.put("lineCount", items.size());
		summary.put("itemCount", itemCount);
		summary.put("customer", customerData);
		summary.put("lines", lines);
		return summary;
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
			addAddressField(groups, "addressLine1", "Address Line 1", true);
			addAddressField(groups, "addressLine2", "Address Line 2", false);
			addAddressField(groups, "city", "City", true);
			addAddressField(groups, "state", "State", false);
			addAddressField(groups, "country", "Country", true);
			addAddressField(groups, "zip", "Zip", true);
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
	
	private void addAddressField(JSONArray groups, String name, String label, boolean required)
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
			throw new WebApplicationException(e, Status.BAD_REQUEST);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
		
	}

}
