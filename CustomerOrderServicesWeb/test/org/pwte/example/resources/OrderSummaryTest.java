package org.pwte.example.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.Response;

import org.junit.Before;
import org.junit.Test;
import org.pwte.example.domain.AbstractCustomer;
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
        customer.setOrders(new HashSet<Order>());
        when(services.loadCustomer()).thenReturn(customer);
    }

    private LineItem line(int productId, String name, String price, long quantity, String amount) {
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

    private Order order(int id, Order.Status status, String total, Date submitted, LineItem... items) {
        Order order = new Order();
        order.setOrderId(id);
        order.setStatus(status);
        order.setTotal(new BigDecimal(total));
        order.setSubmittedTime(submitted);
        Set<LineItem> lines = new HashSet<LineItem>();
        for (LineItem item : items) {
            lines.add(item);
        }
        order.setLineitems(lines);
        customer.getOrders().add(order);
        return order;
    }

    private JSONObject summary(int orderId) {
        Response response = resource.getOrderSummary(orderId);
        assertEquals(200, response.getStatus());
        return (JSONObject) response.getEntity();
    }

    private void assertNotFound(int orderId) {
        try {
            resource.getOrderSummary(orderId);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, e.getResponse().getStatus());
        }
    }

    @Test
    public void summaryOfASubmittedOrder() {
        Date submitted = new Date(1_700_000_000_123L);
        order(7, Order.Status.SUBMITTED, "35.00", submitted,
                line(9, "Pen", "2.50", 2, "5.00"), line(3, "Book", "10.00", 3, "30.00"));
        Address address = new Address();
        address.setCity("Berlin");
        address.setCountry("Germany");
        customer.setAddress(address);

        JSONObject s = summary(7);

        assertEquals(7, s.get("orderId"));
        assertEquals("SUBMITTED", s.get("status"));
        assertEquals(new BigDecimal("35.00"), s.get("total"));
        assertEquals(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(submitted), s.get("submittedTime"));
        assertEquals(2, s.get("lineCount"));
        assertEquals(5L, s.get("itemCount"));
        JSONObject who = (JSONObject) s.get("customer");
        assertEquals("Ann", who.get("name"));
        assertEquals("Berlin", who.get("city"));
        assertEquals("Germany", who.get("country"));
        JSONArray lines = (JSONArray) s.get("lines");
        assertEquals(2, lines.size());
        JSONObject first = (JSONObject) lines.get(0);
        assertEquals(3, first.get("productId"));
        assertEquals("Book", first.get("name"));
        assertEquals(3L, first.get("quantity"));
        assertEquals(new BigDecimal("10.00"), first.get("unitPrice"));
        assertEquals(new BigDecimal("30.00"), first.get("amount"));
        assertEquals(9, ((JSONObject) lines.get(1)).get("productId"));
    }

    @Test
    public void summaryOfAnOpenOrderWithoutAddressHasNoSubmitTimeAndNoCityOrCountry() {
        customer.setOrders(null);
        Order open = new Order();
        open.setOrderId(4);
        open.setStatus(Order.Status.OPEN);
        open.setTotal(BigDecimal.ZERO);
        customer.setOpenOrder(open);

        JSONObject s = summary(4);

        assertEquals("OPEN", s.get("status"));
        assertNull(s.get("submittedTime"));
        assertEquals(0, s.get("lineCount"));
        assertEquals(0L, s.get("itemCount"));
        assertEquals(0, ((JSONArray) s.get("lines")).size());
        JSONObject who = (JSONObject) s.get("customer");
        assertEquals("Ann", who.get("name"));
        assertFalse(who.containsKey("city"));
        assertFalse(who.containsKey("country"));
    }

    @Test
    public void unknownOrderOrOrderOfAnotherCustomerIsNotFound() {
        order(7, Order.Status.OPEN, "1", null);
        assertNotFound(8);
        AbstractCustomer other = new ResidentialCustomer();
        other.setOrders(new HashSet<Order>());
        assertNull(OrderSummary.find(other, 7));
    }

    @Test
    public void missingCustomerIsNotFoundAndPersistenceErrorIsAServerError() throws Exception {
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomer();
        assertNotFound(1);
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        try {
            resource.getOrderSummary(1);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, e.getResponse().getStatus());
        }
    }

    @Test
    public void readingTheSummaryChangesNothing() throws Exception {
        Order order = order(7, Order.Status.OPEN, "30.00", null, line(3, "Book", "10.00", 3, "30.00"));
        summary(7);
        assertEquals(new BigDecimal("30.00"), order.getTotal());
        assertEquals(1, order.getLineitems().size());
        verify(services).loadCustomer();
        verifyNoMoreInteractions(services);
    }
}
