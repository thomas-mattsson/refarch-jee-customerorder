package org.pwte.example.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.ws.rs.WebApplicationException;
import javax.ws.rs.core.HttpHeaders;
import javax.ws.rs.core.Response;

import org.junit.Before;
import org.junit.Test;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.BusinessCustomer;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
import org.pwte.example.domain.Product;
import org.pwte.example.domain.ResidentialCustomer;
import org.pwte.example.exception.CustomerDoesNotExistException;
import org.pwte.example.exception.GeneralPersistenceException;
import org.pwte.example.exception.InvalidOrderException;
import org.pwte.example.exception.InvalidQuantityException;
import org.pwte.example.exception.NoLineItemsException;
import org.pwte.example.exception.OrderModifiedException;
import org.pwte.example.exception.ProductDoesNotExistException;
import org.pwte.example.service.CustomerOrderServices;

import com.ibm.json.java.JSONArray;
import com.ibm.json.java.JSONObject;

/**
 * Characterization tests of the REST resource: HTTP status codes, headers and the mapping of service exceptions.
 * The constructor of the resource does a JNDI lookup that fails outside a server (it is caught and printed), so the
 * field of the service is set by the test.
 */
public class CustomerOrderResourceTest {

    private CustomerOrderResource resource;
    private CustomerOrderServices services;
    private HttpHeaders headers;

    @Before
    public void setUp() {
        resource = new CustomerOrderResource();
        services = mock(CustomerOrderServices.class);
        resource.customerOrderServices = services;
        headers = mock(HttpHeaders.class);
    }

    private void header(String name, String value) {
        when(headers.getRequestHeader(name)).thenReturn(value == null ? null : Arrays.asList(value));
    }

    private static int statusOf(WebApplicationException e) {
        return e.getResponse().getStatus();
    }

    private Order order(long version) {
        Order order = new Order();
        order.setVersion(version);
        return order;
    }

    // ----------------------------------------------------------------------------------- getCustomer

    @Test
    public void getCustomerReturnsTheCustomerWithTheEtagOfTheOpenOrder() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setOpenOrder(order(8));
        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getCustomer();

        assertEquals(200, response.getStatus());
        assertSame(customer, response.getEntity());
        assertEquals(8L, response.getMetadata().getFirst("ETag"));
    }

    @Test
    public void getCustomerWithoutAnOpenOrderHasNoEtag() throws Exception {
        when(services.loadCustomer()).thenReturn(new ResidentialCustomer());
        Response response = resource.getCustomer();
        assertEquals(200, response.getStatus());
        assertNull(response.getMetadata().getFirst("ETag"));
    }

    @Test
    public void getCustomerMapsAMissingCustomerToNotFoundAndAPersistenceErrorToAServerError() throws Exception {
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomer();
        try {
            resource.getCustomer();
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        try {
            resource.getCustomer();
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    // --------------------------------------------------------------------------------- updateAddress

    @Test
    public void updateAddressReturnsNoContent() throws Exception {
        Address address = new Address();
        assertEquals(204, resource.updateAddress(address).getStatus());
        verify(services).updateAddress(address);
    }

    @Test
    public void updateAddressMapsAMissingCustomerToNotFoundAndOtherErrorsToAServerError() throws Exception {
        Address address = new Address();
        doThrow(new CustomerDoesNotExistException()).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    @Test
    public void updateAddressMapsAnInvalidAddressToBadRequest() throws Exception {
        Address address = new Address();
        doThrow(new IllegalArgumentException("city is required")).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    // ----------------------------------------------------------------------------------- addLineItem

    @Test
    public void addLineItemPassesTheIfMatchVersionToTheServiceAndReturnsTheNewEtag() throws Exception {
        LineItem item = new LineItem();
        Order result = order(12);
        when(services.addLineItem(item)).thenReturn(result);
        header("If-Match", "11");

        Response response = resource.addLineItem(item, headers);

        assertEquals(200, response.getStatus());
        assertEquals(11L, item.getVersion());
        assertSame(result, response.getEntity());
        assertEquals(12L, response.getMetadata().getFirst("ETag"));
        assertNotNull(response.getMetadata().getFirst("Location"));
    }

    @Test
    public void addLineItemWithoutIfMatchLeavesTheVersionOfTheItem() throws Exception {
        LineItem item = new LineItem();
        item.setVersion(4);
        when(services.addLineItem(item)).thenReturn(order(4));
        header("If-Match", null);
        resource.addLineItem(item, headers);
        assertEquals(4L, item.getVersion());

        when(headers.getRequestHeader("If-Match")).thenReturn(Collections.<String>emptyList());
        resource.addLineItem(item, headers);
        assertEquals(4L, item.getVersion());
    }

    @Test
    public void addLineItemMapsServiceExceptionsToStatusCodes() throws Exception {
        LineItem item = new LineItem();
        header("If-Match", null);
        Object[][] cases = {
            {new CustomerDoesNotExistException(), 404},
            {new ProductDoesNotExistException(), 404},
            {new InvalidQuantityException(), 400},
            {new OrderModifiedException(), 412},
            {new GeneralPersistenceException(), 500},
        };
        for (Object[] c : cases) {
            doThrow((Throwable) c[0]).when(services).addLineItem(item);
            try {
                resource.addLineItem(item, headers);
                fail("expected " + c[0]);
            } catch (WebApplicationException e) {
                assertEquals(c[0].getClass().getSimpleName(), c[1], statusOf(e));
            }
        }
    }

    // -------------------------------------------------------------------------------- removeLineItem

    @Test
    public void removeLineItemWithoutIfMatchIsPreconditionFailedAndDoesNotCallTheService() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.removeLineItem(3, headers).getStatus());
        when(headers.getRequestHeader("If-Match")).thenReturn(Collections.<String>emptyList());
        assertEquals(412, resource.removeLineItem(3, headers).getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong());
    }

    @Test
    public void removeLineItemReturnsTheOrderWithTheNewEtag() throws Exception {
        Order result = order(6);
        when(services.removeLineItem(3, 5L)).thenReturn(result);
        header("If-Match", "5");

        Response response = resource.removeLineItem(3, headers);

        assertEquals(200, response.getStatus());
        assertSame(result, response.getEntity());
        assertEquals(6L, response.getMetadata().getFirst("ETag"));
    }

    @Test
    public void removeLineItemMapsServiceExceptionsToStatusCodes() throws Exception {
        header("If-Match", "5");
        Object[][] cases = {
            {new CustomerDoesNotExistException(), 404},
            {new ProductDoesNotExistException(), 404},
            {new OrderModifiedException(), 412},
            {new NoLineItemsException(), 500},
        };
        for (Object[] c : cases) {
            doThrow((Throwable) c[0]).when(services).removeLineItem(3, 5L);
            try {
                resource.removeLineItem(3, headers);
                fail("expected " + c[0]);
            } catch (WebApplicationException e) {
                assertEquals(c[0].getClass().getSimpleName(), c[1], statusOf(e));
            }
        }
    }

    @Test
    public void removeLineItemWithQuantityReturnsTheOrderWithTheNewEtag() throws Exception {
        Order result = order(6);
        when(services.removeLineItem(3, 5L, 2L)).thenReturn(result);
        header("If-Match", "5");

        Response response = resource.removeLineItem(3, 2L, headers);

        assertEquals(200, response.getStatus());
        assertSame(result, response.getEntity());
        assertEquals(6L, response.getMetadata().getFirst("ETag"));
    }

    @Test
    public void removeLineItemWithQuantityZeroOrNegativeAnswers400EvenWithoutIfMatch() throws Exception {
        for (long q : new long[] {0, -1, -10}) {
            header("If-Match", null);
            try {
                resource.removeLineItem(3, q, headers);
                fail("expected 400 for quantity " + q);
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
            header("If-Match", "5");
            try {
                resource.removeLineItem(3, q, headers);
                fail("expected 400 for quantity " + q);
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
        }
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithPositiveQuantityWithoutIfMatchIsPreconditionFailed() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.removeLineItem(3, 2L, headers).getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithQuantityMapsInvalidQuantityExceptionTo400() throws Exception {
        header("If-Match", "5");
        doThrow(new InvalidQuantityException()).when(services).removeLineItem(3, 5L, 2L);
        try {
            resource.removeLineItem(3, 2L, headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    // ------------------------------------------------------------------------------------ submitOrder

    @Test
    public void submitOrderWithoutIfMatchIsPreconditionFailed() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.submitOrder(headers).getStatus());
        verify(services, never()).submit(anyLong());
    }

    @Test
    public void submitOrderSubmitsTheVersionAndReturnsNoContent() throws Exception {
        header("If-Match", "9");
        assertEquals(204, resource.submitOrder(headers).getStatus());
        verify(services).submit(9L);
    }

    @Test
    public void submitOrderMapsServiceExceptionsToStatusCodes() throws Exception {
        header("If-Match", "9");
        Object[][] cases = {
            {new CustomerDoesNotExistException(), 404},
            {new OrderModifiedException(), 412},
            {new InvalidOrderException("order total must be at least 10.00"), 400},
            {new NoLineItemsException(), 500},
        };
        for (Object[] c : cases) {
            doThrow((Throwable) c[0]).when(services).submit(9L);
            try {
                resource.submitOrder(headers);
                fail("expected " + c[0]);
            } catch (WebApplicationException e) {
                assertEquals(c[0].getClass().getSimpleName(), c[1], statusOf(e));
            }
        }
    }

    // -------------------------------------------------------------------------------- getOrderHistory

    private static final String FORMAT = "yyyy-MM-dd HH:mm:ss.SSS";

    private static String formatted(long millis) {
        return new java.text.SimpleDateFormat(FORMAT).format(new Date(millis));
    }

    @Test
    public void getOrderHistoryWithoutIfModifiedSinceReturnsTheOrdersWithLastModified() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        Set<Order> orders = new HashSet<Order>();
        orders.add(order(1));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        when(services.loadCustomerHistory()).thenReturn(orders);
        header("If-Modified-Since", null);

        Response response = resource.getOrderHistory(null, null, null, headers);

        assertEquals(200, response.getStatus());
        assertSame(orders, response.getEntity());
        assertEquals(last, response.getMetadata().getFirst("Last-Modified"));
    }

    @Test
    public void getOrderHistoryReturnsOrdersWhenTheClientCopyIsOlder() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        header("If-Modified-Since", formatted(last.getTime() - 5000));
        assertEquals(200, resource.getOrderHistory(null, null, null, headers).getStatus());
    }

    @Test
    public void getOrderHistoryIsNotModifiedWhenTheClientCopyIsAsNewAsTheServerOrNewer() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        for (long client : new long[] {last.getTime(), last.getTime() + 5000}) {
            header("If-Modified-Since", formatted(client));
            assertEquals(304, resource.getOrderHistory(null, null, null, headers).getStatus());
        }
        verify(services, never()).loadCustomerHistory();
    }

    @Test
    public void getOrderHistoryMapsErrorsToStatusCodes() throws Exception {
        header("If-Modified-Since", null);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomerHistory();
        try {
            resource.getOrderHistory(null, null, null, headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).loadCustomerHistory();
        try {
            resource.getOrderHistory(null, null, null, headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
        header("If-Modified-Since", "not a date");
        try {
            resource.getOrderHistory(null, null, null, headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    private Order createOrder(Order.Status status, String totalStr, String submittedTimeStr) throws Exception {
        Order order = new Order();
        order.setStatus(status);
        if (totalStr != null) {
            order.setTotal(new BigDecimal(totalStr));
        }
        if (submittedTimeStr != null) {
            order.setSubmittedTime(new java.text.SimpleDateFormat(FORMAT).parse(submittedTimeStr));
        }
        return order;
    }

    @Test
    public void getOrderHistoryFiltersByStatus() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        
        Order o1 = createOrder(Order.Status.OPEN, "10.00", null);
        Order o2 = createOrder(Order.Status.SUBMITTED, "20.00", "2023-11-20 12:00:00.000");
        Order o3 = createOrder(Order.Status.SHIPPED, "30.00", "2023-11-21 12:00:00.000");
        Order o4 = createOrder(Order.Status.CLOSED, "40.00", "2023-11-22 12:00:00.000");
        Set<Order> orders = new HashSet<Order>(Arrays.asList(o1, o2, o3, o4));
        when(services.loadCustomerHistory()).thenReturn(orders);

        // Test with uppercase status
        Response response = resource.getOrderHistory("SUBMITTED", null, null, headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o2));

        // Test with lowercase status
        response = resource.getOrderHistory("shipped", null, null, headers);
        assertEquals(200, response.getStatus());
        result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o3));

        // Test with invalid status -> 400
        try {
            resource.getOrderHistory("INVALID", null, null, headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryFiltersByMinTotal() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        
        Order o1 = createOrder(Order.Status.OPEN, "10.00", null);
        Order o2 = createOrder(Order.Status.SUBMITTED, "20.50", "2023-11-20 12:00:00.000");
        Order o3 = createOrder(Order.Status.SHIPPED, "30.00", "2023-11-21 12:00:00.000");
        Set<Order> orders = new HashSet<Order>(Arrays.asList(o1, o2, o3));
        when(services.loadCustomerHistory()).thenReturn(orders);

        // Test with minTotal
        Response response = resource.getOrderHistory(null, "20.50", null, headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(2, result.size());
        assertTrue(result.contains(o2));
        assertTrue(result.contains(o3));

        // Test with invalid minTotal -> 400
        try {
            resource.getOrderHistory(null, "abc", null, headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryFiltersBySince() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        
        Order o1 = createOrder(Order.Status.OPEN, "10.00", null); // never submitted
        Order o2 = createOrder(Order.Status.SUBMITTED, "20.00", "2023-11-20 12:00:00.000");
        Order o3 = createOrder(Order.Status.SHIPPED, "30.00", "2023-11-21 12:00:00.000");
        Set<Order> orders = new HashSet<Order>(Arrays.asList(o1, o2, o3));
        when(services.loadCustomerHistory()).thenReturn(orders);

        // Test with since
        Response response = resource.getOrderHistory(null, null, "2023-11-21 00:00:00.000", headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o3));

        // Test with invalid since -> 400
        try {
            resource.getOrderHistory(null, null, "not-a-date", headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryFiltersByMultipleParameters() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        
        Order o1 = createOrder(Order.Status.SUBMITTED, "10.00", "2023-11-20 12:00:00.000");
        Order o2 = createOrder(Order.Status.SUBMITTED, "20.00", "2023-11-20 12:00:00.000");
        Order o3 = createOrder(Order.Status.SHIPPED, "30.00", "2023-11-21 12:00:00.000");
        Set<Order> orders = new HashSet<Order>(Arrays.asList(o1, o2, o3));
        when(services.loadCustomerHistory()).thenReturn(orders);

        // Test both status and minTotal
        Response response = resource.getOrderHistory("SUBMITTED", "15.00", null, headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o2));

        // Test all three
        response = resource.getOrderHistory("SHIPPED", "25.00", "2023-11-21 00:00:00.000", headers);
        assertEquals(200, response.getStatus());
        result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o3));
    }

    @Test
    public void getOrderHistoryReturns304BeforeFilteringWhenClientCopyIsCurrent() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", formatted(last.getTime()));

        Response response = resource.getOrderHistory("OPEN", "10.00", "2023-11-21 00:00:00.000", headers);
        assertEquals(304, response.getStatus());
        verify(services, never()).loadCustomerHistory();
    }

    // ----------------------------------------------------------------------------- getCustomerFormMeta

    private static List<String> fieldNames(JSONObject data) {
        JSONArray groups = (JSONArray) data.get("formData");
        java.util.ArrayList<String> names = new java.util.ArrayList<String>();
        for (Object g : groups) {
            names.add((String) ((JSONObject) g).get("name"));
        }
        return names;
    }

    @Test
    public void getCustomerFormMetaForABusinessCustomer() throws Exception {
        when(services.loadCustomer()).thenReturn(new BusinessCustomer());
        Response response = resource.getCustomerFormMeta();
        JSONObject data = (JSONObject) response.getEntity();

        assertEquals(200, response.getStatus());
        assertEquals("business", data.get("type"));
        assertEquals("Business Customer", data.get("label"));
        assertEquals(Arrays.asList("name", "description", "businessPartner", "volumeDiscount",
                "addressLine1", "addressLine2", "city", "state", "country", "zip"), fieldNames(data));
        JSONObject name = (JSONObject) ((JSONArray) data.get("formData")).get(0);
        assertEquals("true", name.get("readonly"));
        JSONObject description = (JSONObject) ((JSONArray) data.get("formData")).get(1);
        assertEquals("text", description.get("type"));
        assertNull(description.get("readonly"));
    }

    @Test
    public void getCustomerFormMetaForAResidentialCustomer() throws Exception {
        when(services.loadCustomer()).thenReturn(new ResidentialCustomer());
        JSONObject data = (JSONObject) resource.getCustomerFormMeta().getEntity();

        assertEquals("residential", data.get("type"));
        assertEquals("Residential Customer", data.get("label"));
        assertEquals(Arrays.asList("name", "frequentCustomer", "householdSize",
                "addressLine1", "addressLine2", "city", "state", "country", "zip"), fieldNames(data));
        JSONObject size = (JSONObject) ((JSONArray) data.get("formData")).get(2);
        assertEquals("number", size.get("type"));
        assertEquals("true", size.get("required"));
        assertEquals("{min:1,max:10,places:0}", size.get("constraints"));
    }

    private void assertAddressFields(JSONObject data, int first) {
        JSONArray groups = (JSONArray) data.get("formData");
        String[][] expected = {
            {"addressLine1", "Address Line 1", "true"},
            {"addressLine2", "Address Line 2", null},
            {"city", "City", "true"},
            {"state", "State", null},
            {"country", "Country", "true"},
            {"zip", "Zip", "true"},
        };
        assertEquals(first + expected.length, groups.size());
        for (int i = 0; i < expected.length; i++) {
            JSONObject field = (JSONObject) groups.get(first + i);
            assertEquals(expected[i][0], field.get("name"));
            assertEquals(expected[i][1], field.get("label"));
            assertEquals("text", field.get("type"));
            assertEquals(expected[i][2], field.get("required"));
        }
    }

    @Test
    public void getCustomerFormMetaListsTheAddressFieldsAfterTheTypeFieldsForBothCustomerTypes() throws Exception {
        when(services.loadCustomer()).thenReturn(new BusinessCustomer());
        assertAddressFields((JSONObject) resource.getCustomerFormMeta().getEntity(), 4);
        when(services.loadCustomer()).thenReturn(new ResidentialCustomer());
        assertAddressFields((JSONObject) resource.getCustomerFormMeta().getEntity(), 3);
    }

    @Test
    public void getCustomerFormMetaMapsErrorsToStatusCodes() throws Exception {
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomer();
        try {
            resource.getCustomerFormMeta();
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        try {
            resource.getCustomerFormMeta();
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    // -------------------------------------------------------------------------------------- updateInfo

    @Test
    public void updateInfoPassesTheMapToTheServiceAndReturnsNoContent() throws Exception {
        HashMap<String, Object> info = new HashMap<String, Object>();
        info.put("type", "BUSINESS");
        assertEquals(204, resource.updateInfo(info).getStatus());
        verify(services).updateInfo(info);
    }

    @Test
    public void updateInfoMapsErrorsToStatusCodes() throws Exception {
        HashMap<String, Object> info = new HashMap<String, Object>();
        doThrow(new CustomerDoesNotExistException()).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new IllegalArgumentException("type must be BUSINESS or RESIDENTIAL")).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
        doThrow(new ClassCastException()).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    // -------------------------------------------------------------------------------- getOrderSummary

    private Product product(int id, String name, String price) {
        Product p = new Product();
        p.setProductId(id);
        p.setName(name);
        p.setPrice(new BigDecimal(price));
        return p;
    }

    private LineItem lineItem(Order order, Product product, long quantity, String amount) {
        LineItem li = new LineItem();
        li.setOrderId(order.getOrderId());
        li.setProductId(product.getProductId());
        li.setProduct(product);
        li.setQuantity(quantity);
        li.setAmount(new BigDecimal(amount));
        li.setOrder(order);
        Set<LineItem> items = order.getLineitems() == null ? new HashSet<LineItem>() : order.getLineitems();
        items.add(li);
        order.setLineitems(items);
        return li;
    }

    @Test
    public void getOrderSummaryForOpenOrderReturnsCorrectSummaryWithSortedLines() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Jane Doe");
        Address address = new Address();
        address.setCity("New York");
        address.setCountry("USA");
        customer.setAddress(address);

        Order order = new Order();
        order.setOrderId(10);
        order.setStatus(Order.Status.OPEN);
        order.setTotal(new BigDecimal("50.00"));
        order.setSubmittedTime(null);
        customer.setOpenOrder(order);

        Product p3 = product(3, "Keyboard", "20.00");
        Product p1 = product(1, "Mouse", "10.00");

        lineItem(order, p3, 2, "40.00");
        lineItem(order, p1, 1, "10.00");

        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(10);
        assertEquals(200, response.getStatus());

        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(10, summary.get("orderId"));
        assertEquals("OPEN", summary.get("status"));
        assertEquals(new BigDecimal("50.00"), summary.get("total"));
        assertNull(summary.get("submittedTime"));
        assertEquals(2, summary.get("lineCount"));
        assertEquals(3L, summary.get("itemCount"));

        JSONObject cust = (JSONObject) summary.get("customer");
        assertEquals("Jane Doe", cust.get("name"));
        assertEquals("New York", cust.get("city"));
        assertEquals("USA", cust.get("country"));

        JSONArray lines = (JSONArray) summary.get("lines");
        assertEquals(2, lines.size());

        JSONObject line0 = (JSONObject) lines.get(0);
        assertEquals(1, line0.get("productId"));
        assertEquals("Mouse", line0.get("name"));
        assertEquals(1L, line0.get("quantity"));
        assertEquals(new BigDecimal("10.00"), line0.get("unitPrice"));
        assertEquals(new BigDecimal("10.00"), line0.get("amount"));

        JSONObject line1 = (JSONObject) lines.get(1);
        assertEquals(3, line1.get("productId"));
        assertEquals("Keyboard", line1.get("name"));
        assertEquals(2L, line1.get("quantity"));
        assertEquals(new BigDecimal("20.00"), line1.get("unitPrice"));
        assertEquals(new BigDecimal("40.00"), line1.get("amount"));
    }

    @Test
    public void getOrderSummaryForSubmittedOrderInHistoryFormatsSubmittedTimeAndOmitsAddressWhenCustomerHasNone() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("John Smith");
        customer.setAddress(null);

        Date submittedDate = new java.text.SimpleDateFormat(FORMAT).parse("2024-03-15 14:30:00.123");
        Order order = new Order();
        order.setOrderId(20);
        order.setStatus(Order.Status.SUBMITTED);
        order.setTotal(new BigDecimal("100.00"));
        order.setSubmittedTime(submittedDate);

        Set<Order> history = new HashSet<Order>();
        history.add(order);
        customer.setOrders(history);

        Product p = product(5, "Monitor", "100.00");
        lineItem(order, p, 1, "100.00");

        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(20);
        assertEquals(200, response.getStatus());

        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(20, summary.get("orderId"));
        assertEquals("SUBMITTED", summary.get("status"));
        assertEquals(new BigDecimal("100.00"), summary.get("total"));
        assertEquals("2024-03-15 14:30:00.123", summary.get("submittedTime"));
        assertEquals(1, summary.get("lineCount"));
        assertEquals(1L, summary.get("itemCount"));

        JSONObject cust = (JSONObject) summary.get("customer");
        assertEquals("John Smith", cust.get("name"));
        assertNull(cust.get("city"));
        assertNull(cust.get("country"));
    }

    @Test
    public void getOrderSummaryForOrderWithNoLineItems() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Bob");
        Order order = new Order();
        order.setOrderId(5);
        order.setStatus(Order.Status.OPEN);
        order.setTotal(BigDecimal.ZERO);
        customer.setOpenOrder(order);

        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(5);
        assertEquals(200, response.getStatus());

        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(0, summary.get("lineCount"));
        assertEquals(0L, summary.get("itemCount"));
        JSONArray lines = (JSONArray) summary.get("lines");
        assertEquals(0, lines.size());
    }

    @Test
    public void getOrderSummaryReturns404WhenOrderDoesNotExistForCustomer() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        Order order = new Order();
        order.setOrderId(10);
        customer.setOpenOrder(order);
        when(services.loadCustomer()).thenReturn(customer);

        try {
            resource.getOrderSummary(999);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
    }

    @Test
    public void getOrderSummaryReturns404WhenCustomerDoesNotExist() throws Exception {
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomer();
        try {
            resource.getOrderSummary(10);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
    }

    @Test
    public void getOrderSummaryReturns500WhenPersistenceExceptionOccurs() throws Exception {
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        try {
            resource.getOrderSummary(10);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }
}
