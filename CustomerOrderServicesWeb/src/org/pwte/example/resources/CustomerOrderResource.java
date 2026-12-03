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
import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Context;
import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.MultivaluedMap;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.Response.Status;
import javax.ws.rs.core.UriInfo;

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
	@Context
	UriInfo uriInfo;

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

	/** Maps a failure of an update call to the HTTP status: unknown customer 404, invalid input 400, else 500. */
	private static WebApplicationException updateFailure(Exception e)
	{
		if(e instanceof CustomerDoesNotExistException) return new WebApplicationException(Status.NOT_FOUND);
		if(e instanceof IllegalArgumentException) return new WebApplicationException(Status.BAD_REQUEST);
		return new WebApplicationException();
	}
	
	private static Long ifMatchVersion(HttpHeaders headers) {
		if(headers == null) return null;
		List<String> matchHeaders = headers.getRequestHeader("If-Match");
		if(matchHeaders != null && !matchHeaders.isEmpty())
		{
			return Long.valueOf(matchHeaders.get(0));
		}
		return null;
	}

	private Long parseQuantity() {
		if(uriInfo == null) return null;
		MultivaluedMap<String, String> params = uriInfo.getQueryParameters();
		if(params == null) return null;
		String q = params.getFirst("quantity");
		if(q == null || q.trim().isEmpty()) return null;
		try {
			return Long.valueOf(q);
		} catch (NumberFormatException e) {
			throw new WebApplicationException(Status.BAD_REQUEST);
		}
	}

	private static WebApplicationException orderFailure(Exception e)
	{
		if(e instanceof WebApplicationException) return (WebApplicationException) e;
		if(e instanceof CustomerDoesNotExistException || e instanceof ProductDoesNotExistException)
			return new WebApplicationException(Status.NOT_FOUND);
		if(e instanceof InvalidQuantityException || e instanceof InvalidOrderException)
			return new WebApplicationException(Status.BAD_REQUEST);
		if(e instanceof OrderModifiedException)
			return new WebApplicationException(Status.PRECONDITION_FAILED);
		return new WebApplicationException(e);
	}

	@POST
	@Path("/OpenOrder/LineItem")
	@Consumes(MediaType.APPLICATION_JSON)
	@Produces(MediaType.APPLICATION_JSON)
	public Response addLineItem(LineItem lineItem, @Context HttpHeaders headers)
	{
		try {
			Long version = ifMatchVersion(headers);
			if(version != null)
			{
				lineItem.setVersion(version);
			}
			Order openOrder = customerOrderServices.addLineItem(lineItem);
			System.out.println("Open Order -> " + openOrder.getVersion());
			return Response.ok(openOrder).header("ETag", openOrder.getVersion()).location(new URI("Customer")).build();
		} catch (Exception e) {
			throw orderFailure(e);
		}
	}
	
	@DELETE
	@Path("/OpenOrder/LineItem/{productId}")
	@Produces(MediaType.APPLICATION_JSON)
	public Response removeLineItem(@PathParam(value="productId") int productId, @Context HttpHeaders headers)
	{
		try {
			Long quantity = parseQuantity();
			if(quantity != null && quantity <= 0)
			{
				return Response.status(Status.BAD_REQUEST).build();
			}
			Long version = ifMatchVersion(headers);
			if(version == null)
			{
				return Response.status(Status.PRECONDITION_FAILED).build();
			}
			Order openOrder = customerOrderServices.removeLineItem(productId, quantity, version);
			return Response.ok(openOrder).header("ETag", openOrder.getVersion()).build();
		} catch (Exception e) {
			throw orderFailure(e);
		}
	}
	
	@POST
	@Path("/OpenOrder")
	public Response submitOrder(@Context HttpHeaders headers)
	{
		try {
			Long version = ifMatchVersion(headers);
			if(version == null)
			{
				return Response.status(Status.PRECONDITION_FAILED).build();
			}
			customerOrderServices.submit(version);
			return Response.noContent().build();
		} catch (Exception e) {
			throw orderFailure(e);
		}
	}
	
	@GET
	@Path("/Orders")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderHistory(@Context HttpHeaders headers)
	{
		try {
			Date lastModified = customerOrderServices.getOrderHistoryLastUpdatedTime();
			List<String> matchHeaders = headers != null ? headers.getRequestHeader("If-Modified-Since") : null;
			if ((matchHeaders != null) && (matchHeaders.size() > 0)) {
				SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
				Date headerDate = dateFormat.parse(matchHeaders.get(0));
				if (headerDate.getTime() >= lastModified.getTime()) {
					return Response.notModified().build();
				}
			}
			Set<Order> orders = customerOrderServices.loadCustomerHistory();
			Set<Order> filtered = OrderFilter.filter(orders, uriInfo);
			return Response.ok(filtered).lastModified(lastModified).build();
		} catch (WebApplicationException e) {
			throw e;
		} catch (CustomerDoesNotExistException e) {
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw new WebApplicationException();
		}
	}

	@GET
	@Path("/Orders/{orderId}/Summary")
	@Produces(MediaType.APPLICATION_JSON)
	public Response getOrderSummary(@PathParam(value="orderId") int orderId)
	{
		try {
			AbstractCustomer customer = customerOrderServices.loadCustomer();
			Set<Order> orders = customer.getOrders();
			if(orders != null)
			{
				for(Order order : orders)
				{
					if(order.getOrderId() == orderId)
					{
						return Response.ok(OrderSummary.build(customer, order)).build();
					}
				}
			}
			throw new WebApplicationException(Status.NOT_FOUND);
		} catch (Exception e) {
			throw orderFailure(e);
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
			
			groups.add(formField("name", "Name", "string", "true"));
			if(customer instanceof BusinessCustomer)
			{
				data.put("type","business");
				data.put("label","Business Customer");
				groups.add(formField("description", "Description", "text", null));
				groups.add(formField("businessPartner", "Business Partner", "string", "true"));
				groups.add(formField("volumeDiscount", "Volume Discount", "string", "true"));
			}
			else
			{
				data.put("type","residential");
				data.put("label","Residential Customer");
				groups.add(formField("frequentCustomer", "Frequent Customer", "string", "true"));
				JSONObject hs = formField("householdSize", "Household Size", "number", null);
				hs.put("constraints", "{min:1,max:10,places:0}");
				hs.put("required", "true");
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

	private static JSONObject formField(String name, String label, String type, String readonly)
	{
		JSONObject field = new JSONObject();
		field.put("name", name);
		field.put("label", label);
		field.put("type", type);
		if(readonly != null) field.put("readonly", readonly);
		return field;
	}

	private static void addAddressFields(JSONArray groups)
	{
		String[][] fields = {
				{"addressLine1", "Address Line 1", "true"}, {"addressLine2", "Address Line 2", null},
				{"city", "City", "true"}, {"state", "State", null},
				{"country", "Country", "true"}, {"zip", "Zip", "true"}};
		for(String[] f : fields)
		{
			JSONObject field = formField(f[0], f[1], "text", null);
			if(f[2] != null) field.put("required", f[2]);
			groups.add(field);
		}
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

}
