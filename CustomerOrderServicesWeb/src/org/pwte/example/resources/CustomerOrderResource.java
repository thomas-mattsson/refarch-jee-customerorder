package org.pwte.example.resources;

import java.net.URI;
import java.text.SimpleDateFormat;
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
		try { customerOrderServices.updateAddress(address); } catch (Exception e) { throw failure(e); }
		return Response.noContent().build();
	}
	
	@POST
	@Path("/OpenOrder/LineItem")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response addLineItem(LineItem lineItem,@Context HttpHeaders headers)
	{
		
		try {
			Long version = ifMatch(headers);
			if(version != null) lineItem.setVersion(version);
			Order openOrder = customerOrderServices.addLineItem(lineItem);
			System.out.println("Open Order -> " + openOrder.getVersion());
			return Response.ok(openOrder).header("ETag", openOrder.getVersion()).location(new URI("Customer")).build();
		} catch (Exception e) {
			throw orderFailure(e);
		}
		
	}
	
	public Response removeLineItem(int productId,HttpHeaders headers)
	{
		return removeLineItem(productId, null, headers);
	}

	@DELETE
	@Path("/OpenOrder/LineItem/{productId}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response removeLineItem(@PathParam(value="productId") int productId,@QueryParam("quantity") String quantity,@Context HttpHeaders headers)
	{
		try {
			Long units = parseQuantity(quantity);
			Long version = ifMatch(headers);
			if(version == null) return Response.status(Status.PRECONDITION_FAILED).build();
			Order openOrder = units == null ? customerOrderServices.removeLineItem(productId,version)
					: customerOrderServices.removeLineItem(productId,version,units);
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
			Long version = ifMatch(headers);
			if(version == null) return Response.status(Status.PRECONDITION_FAILED).build();
			customerOrderServices.submit(version);
			return Response.noContent().build();
		}
		catch (Exception e) {
			throw orderFailure(e);
		}
	}

	private Long ifMatch(HttpHeaders headers)
	{
		List<String> matchHeaders = headers.getRequestHeader("If-Match");
		if(matchHeaders == null || matchHeaders.isEmpty()) return null;
		return new Long(matchHeaders.get(0));
	}

	private Long parseQuantity(String quantity) throws InvalidQuantityException
	{
		if(quantity == null) return null;
		try {
			long units = Long.parseLong(quantity.trim());
			if(units > 0) return units;
		} catch (NumberFormatException e) {
			// answered like a quantity of 0 or less
		}
		throw new InvalidQuantityException();
	}

	private WebApplicationException orderFailure(Exception e)
	{
		if(e instanceof CustomerDoesNotExistException || e instanceof ProductDoesNotExistException)
			return new WebApplicationException(Status.NOT_FOUND);
		if(e instanceof InvalidQuantityException)
			return new WebApplicationException(Response.status(Status.BAD_REQUEST).entity(e.getMessage()).build());
		if(e instanceof OrderModifiedException) return new WebApplicationException(Status.PRECONDITION_FAILED);
		return new WebApplicationException(e);
	}
	
	public Response getOrderHistory(HttpHeaders headers)
	{
		return getOrderHistory(headers, null, null, null);
	}

	@GET
	@Path("/Orders")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderHistory(@Context HttpHeaders headers,
			@QueryParam("status") String status,
			@QueryParam("minTotal") String minTotal,
			@QueryParam("since") String since)
	{
		OrderHistoryFilter filter = OrderHistoryFilter.of(status, minTotal, since);
		try {
			Date lastModified = customerOrderServices.getOrderHistoryLastUpdatedTime();
			List<String> matchHeaders = headers.getRequestHeader("If-Modified-Since");
			
			if((matchHeaders != null) && (matchHeaders.size()>0))
			{
				SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
				Date headerDate = dateFormat.parse(matchHeaders.get(0));
				if(headerDate.getTime() >= lastModified.getTime())
				{
					return Response.notModified().build();
				}
			}
			Set<Order> orders = filter.apply(customerOrderServices.loadCustomerHistory());
			return Response.ok(orders).lastModified(lastModified).build();
			
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
	}

	@GET
	@Path("/Orders/{orderId}/Summary")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderSummary(@PathParam("orderId") int orderId)
	{
		AbstractCustomer customer;
		try { customer = customerOrderServices.loadCustomer(); } catch (Exception e) { throw failure(e); }
		Order order = OrderSummary.find(customer, orderId);
		if(order == null) throw new WebApplicationException(Status.NOT_FOUND);
		return Response.ok(OrderSummary.of(customer, order)).build();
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
				addBusinessFields(data, groups);
			}
			else
			{
				addResidentialFields(data, groups);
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
	
	private void addBusinessFields(JSONObject data, JSONArray groups)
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

	private void addResidentialFields(JSONObject data, JSONArray groups)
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

	private void addAddressFields(JSONArray groups)
	{
		groups.add(addressField("addressLine1", "Address Line 1", true));
		groups.add(addressField("addressLine2", "Address Line 2", false));
		groups.add(addressField("city", "City", true));
		groups.add(addressField("state", "State", false));
		groups.add(addressField("country", "Country", true));
		groups.add(addressField("zip", "Zip", true));
	}

	private JSONObject addressField(String name, String label, boolean required)
	{
		JSONObject field = new JSONObject();
		field.put("name", name);
		field.put("label", label);
		field.put("type", "text");
		if(required) field.put("required", "true");
		return field;
	}

	private WebApplicationException failure(Exception e)
	{
		if(e instanceof CustomerDoesNotExistException) return new WebApplicationException(Status.NOT_FOUND);
		if(e instanceof IllegalArgumentException)
			return new WebApplicationException(Response.status(Status.BAD_REQUEST).entity(e.getMessage()).build());
		return new WebApplicationException();
	}
	
	@POST
	@Path("/Info")
	@Consumes(MediaType.APPLICATION_JSON)
	public Response updateInfo(HashMap<String, Object> info)
	{
		try {
			customerOrderServices.updateInfo(info);
		} catch (Exception e) {
			throw failure(e);
		}
		return Response.noContent().build();
	}

}
