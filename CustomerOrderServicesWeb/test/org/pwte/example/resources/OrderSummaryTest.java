package org.pwte.example.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.HashSet;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;

import org.junit.Before;
import org.junit.Test;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
import org.pwte.example.domain.Product;
import org.pwte.example.domain.ResidentialCustomer;
import org.pwte.example.exception.CustomerDoesNotExistException;
import org.pwte.example.exception.GeneralPersistenceException;
import org.pwte.example.service.CustomerOrderServices;

import com.ibm.json.java.JSONArray;
import com.ibm.json.java.JSONObject;

/** Tests of GET /Customer/Orders/{orderId}/Summary. */
public class OrderSummaryTest {

    private CustomerOrderResource resource;
    private CustomerOrderServices services;
    private ResidentialCustomer customer;

    @Before
    public void setUp() throws Exception {
        resource = new CustomerOrderResource();
        services = mock(CustomerOrderServices.class);
        resource.customerOrderServices = services;
        customer = new ResidentialCustomer();
        customer.setName("Ann");
        when(services.loadCustomer()).thenReturn(customer);
    }

    private static LineItem line(int productId, String name, String price, long quantity, String amount) {
        Product product = new Product();
        product.setProductId(productId);
        product.setName(name);
        product.setPrice(new BigDecimal(price));
        LineItem item = new LineItem();
        item.setProductId(productId);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setAmount(new BigDecimal(amount));
        return item;
    }

    private static Order order(int id, Order.Status status, String total, LineItem... items) {
        Order order = new Order();
        order.setOrderId(id);
        order.setStatus(status);
        order.setTotal(new BigDecimal(total));
        order.setLineitems(new HashSet<LineItem>(Arrays.asList(items)));
        return order;
    }

    private JSONObject summary(int orderId) {
        Response response = resource.getOrderSummary(orderId);
        assertEquals(200, response.getStatus());
        return (JSONObject) response.getEntity();
    }

    private int statusOfFailure(int orderId) {
        try {
            resource.getOrderSummary(orderId);
        } catch (WebApplicationException e) {
            return e.getResponse().getStatus();
        }
        fail("expected a failure");
        return 0;
    }

    @Test
    public void summaryOfASubmittedOrderHasTheTotalsAndTheLinesOrderedByProductId() throws Exception {
        Order order = order(7, Order.Status.SUBMITTED, "35.00",
                line(30, "Pen", "2.50", 4, "10.00"), line(10, "Ink", "5.00", 5, "25.00"));
        order.setSubmittedTime(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").parse("2023-05-01 12:34:56.789"));
        customer.setOrders(new HashSet<Order>(Arrays.asList(order, order(8, Order.Status.OPEN, "0"))));
        Address address = new Address();
        address.setCity("Berlin");
        address.setCountry("Germany");
        customer.setAddress(address);

        JSONObject json = summary(7);

        assertEquals(7, json.get("orderId"));
        assertEquals("SUBMITTED", json.get("status"));
        assertEquals(new BigDecimal("35.00"), json.get("total"));
        assertEquals("2023-05-01 12:34:56.789", json.get("submittedTime"));
        assertEquals(2, json.get("lineCount"));
        assertEquals(9L, json.get("itemCount"));
        JSONObject cust = (JSONObject) json.get("customer");
        assertEquals("Ann", cust.get("name"));
        assertEquals("Berlin", cust.get("city"));
        assertEquals("Germany", cust.get("country"));
        JSONArray lines = (JSONArray) json.get("lines");
        assertEquals(2, lines.size());
        JSONObject first = (JSONObject) lines.get(0);
        assertEquals(10, first.get("productId"));
        assertEquals("Ink", first.get("name"));
        assertEquals(5L, first.get("quantity"));
        assertEquals(new BigDecimal("5.00"), first.get("unitPrice"));
        assertEquals(new BigDecimal("25.00"), first.get("amount"));
        assertEquals(30, ((JSONObject) lines.get(1)).get("productId"));
    }

    @Test
    public void summaryOfAnOpenOrderWithoutLinesAndWithoutAddress() throws Exception {
        customer.setOrders(new HashSet<Order>(Arrays.asList(order(8, Order.Status.OPEN, "0"))));

        JSONObject json = summary(8);

        assertEquals("OPEN", json.get("status"));
        assertTrue(json.containsKey("submittedTime"));
        assertNull(json.get("submittedTime"));
        assertEquals(0, json.get("lineCount"));
        assertEquals(0L, json.get("itemCount"));
        assertEquals(0, ((JSONArray) json.get("lines")).size());
        JSONObject cust = (JSONObject) json.get("customer");
        assertEquals("Ann", cust.get("name"));
        assertFalse(cust.containsKey("city"));
        assertFalse(cust.containsKey("country"));
    }

    @Test
    public void readingTheSummaryChangesNothing() throws Exception {
        Order order = order(7, Order.Status.OPEN, "25.00", line(10, "Ink", "5.00", 5, "25.00"));
        customer.setOrders(new HashSet<Order>(Arrays.asList(order)));
        summary(7);
        assertEquals(new BigDecimal("25.00"), order.getTotal());
        assertEquals(1, order.getLineitems().size());
        assertEquals(5L, order.getLineitems().iterator().next().getQuantity());
        verify(services).loadCustomer();
        verifyNoMoreInteractions(services);
    }

    @Test
    public void anUnknownOrderOrTheOrderOfAnotherCustomerIsNotFound() throws Exception {
        customer.setOrders(new HashSet<Order>(Arrays.asList(order(7, Order.Status.OPEN, "0"))));
        assertEquals(404, statusOfFailure(99));
        customer.setOrders(null);
        assertEquals(404, statusOfFailure(7));
    }

    @Test
    public void aMissingCustomerIsNotFoundAndAPersistenceErrorIsAServerError() throws Exception {
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomer();
        assertEquals(404, statusOfFailure(7));
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        assertEquals(500, statusOfFailure(7));
    }
}
