package org.pwte.example.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertFalse;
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
import org.pwte.example.domain.AbstractCustomer;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.BusinessCustomer;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
import org.pwte.example.domain.Product;
import org.pwte.example.domain.ResidentialCustomer;
import org.pwte.example.exception.CustomerDoesNotExistException;
import org.pwte.example.exception.GeneralPersistenceException;
import org.pwte.example.exception.InvalidQuantityException;
import org.pwte.example.exception.NoLineItemsException;
import org.pwte.example.exception.OrderModifiedException;
import org.pwte.example.exception.OrderNotSubmittableException;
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

    private Order orderWith(int id, Order.Status status, String total, Date submittedTime) {
        Order order = new Order();
        order.setOrderId(id);
        order.setStatus(status);
        if (total != null) {
            order.setTotal(new BigDecimal(total));
        }
        order.setSubmittedTime(submittedTime);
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
    public void updateAddressMapsInvalidInputToBadRequest() throws Exception {
        Address address = new Address();
        doThrow(new IllegalArgumentException("city is missing or blank")).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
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
    public void removeLineItemWithAQuantityPassesItToTheService() throws Exception {
        Order result = order(6);
        when(services.removeLineItem(3, 5L, 2L)).thenReturn(result);
        header("If-Match", "5");

        Response response = resource.removeLineItem(3, headers, "2");

        assertEquals(200, response.getStatus());
        assertSame(result, response.getEntity());
        assertEquals(6L, response.getMetadata().getFirst("ETag"));
        verify(services, never()).removeLineItem(anyInt(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityWithoutIfMatchIsPreconditionFailed() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.removeLineItem(3, headers, "2").getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAnInvalidQuantityIsBadRequest() throws Exception {
        header("If-Match", "5");
        assertEquals(400, resource.removeLineItem(3, headers, "abc").getStatus());
        doThrow(new InvalidQuantityException()).when(services).removeLineItem(3, 5L, 0L);
        doThrow(new InvalidQuantityException()).when(services).removeLineItem(3, 5L, -1L);
        for (String quantity : new String[] {"0", "-1"}) {
            try {
                resource.removeLineItem(3, headers, quantity);
                fail();
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
        }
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
            {new NoLineItemsException(), 500},
            {new OrderNotSubmittableException("The total of the order is less than the minimum"), 400},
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

        Response response = resource.getOrderHistory(headers);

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
        assertEquals(200, resource.getOrderHistory(headers).getStatus());
    }

    @Test
    public void getOrderHistoryIsNotModifiedWhenTheClientCopyIsAsNewAsTheServerOrNewer() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        for (long client : new long[] {last.getTime(), last.getTime() + 5000}) {
            header("If-Modified-Since", formatted(client));
            assertEquals(304, resource.getOrderHistory(headers).getStatus());
        }
        verify(services, never()).loadCustomerHistory();
    }

    @Test
    public void getOrderHistoryMapsErrorsToStatusCodes() throws Exception {
        header("If-Modified-Since", null);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomerHistory();
        try {
            resource.getOrderHistory(headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).loadCustomerHistory();
        try {
            resource.getOrderHistory(headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
        header("If-Modified-Since", "not a date");
        try {
            resource.getOrderHistory(headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryFiltersByStatusCaseInsensitive() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order o1 = orderWith(1, Order.Status.OPEN, "10.00", null);
        Order o2 = orderWith(2, Order.Status.SUBMITTED, "20.00", new Date(1_600_000_000_000L));
        Order o3 = orderWith(3, Order.Status.SHIPPED, "30.00", new Date(1_600_000_000_000L));
        Order o4 = orderWith(4, Order.Status.CLOSED, "40.00", new Date(1_600_000_000_000L));
        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(o1, o2, o3, o4));
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response resp = resource.getOrderHistory(headers, "OPEN", null, null);
        assertEquals(200, resp.getStatus());
        Set<?> result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o1));

        resp = resource.getOrderHistory(headers, "submitted", null, null);
        assertEquals(200, resp.getStatus());
        result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o2));

        resp = resource.getOrderHistory(headers, "sHiPpEd", null, null);
        assertEquals(200, resp.getStatus());
        result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o3));

        resp = resource.getOrderHistory(headers, "closed", null, null);
        assertEquals(200, resp.getStatus());
        result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o4));
    }

    @Test
    public void getOrderHistoryWithInvalidStatusReturns400() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", null);

        for (String invalid : new String[] {"INVALID", "pending", "ARCHIVED", "", "   "}) {
            Response resp = resource.getOrderHistory(headers, invalid, null, null);
            assertEquals("Expected 400 for status: " + invalid, 400, resp.getStatus());
        }
    }

    @Test
    public void getOrderHistoryFiltersByMinTotal() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order o1 = orderWith(1, Order.Status.OPEN, "10.00", null);
        Order o2 = orderWith(2, Order.Status.SUBMITTED, "50.50", new Date(1_600_000_000_000L));
        Order o3 = orderWith(3, Order.Status.SHIPPED, "100.00", new Date(1_600_000_000_000L));
        Order o4 = orderWith(4, Order.Status.CLOSED, null, new Date(1_600_000_000_000L));
        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(o1, o2, o3, o4));
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response resp = resource.getOrderHistory(headers, null, "50.50", null);
        assertEquals(200, resp.getStatus());
        Set<?> result = (Set<?>) resp.getEntity();
        assertEquals(2, result.size());
        assertTrue(result.contains(o2));
        assertTrue(result.contains(o3));

        resp = resource.getOrderHistory(headers, null, "100.00", null);
        assertEquals(200, resp.getStatus());
        result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o3));

        resp = resource.getOrderHistory(headers, null, "100.01", null);
        assertEquals(200, resp.getStatus());
        result = (Set<?>) resp.getEntity();
        assertEquals(0, result.size());
    }

    @Test
    public void getOrderHistoryWithInvalidMinTotalReturns400() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", null);

        for (String invalid : new String[] {"abc", "12.3.4", "", "  ", "$100"}) {
            Response resp = resource.getOrderHistory(headers, null, invalid, null);
            assertEquals("Expected 400 for minTotal: " + invalid, 400, resp.getStatus());
        }
    }

    @Test
    public void getOrderHistoryFiltersBySince() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        long t1 = 1_600_000_000_000L;
        long t2 = 1_650_000_000_000L;
        long t3 = 1_700_000_000_000L;
        Order o1 = orderWith(1, Order.Status.OPEN, "10.00", null);
        Order o2 = orderWith(2, Order.Status.SUBMITTED, "20.00", new Date(t1));
        Order o3 = orderWith(3, Order.Status.SHIPPED, "30.00", new Date(t2));
        Order o4 = orderWith(4, Order.Status.CLOSED, "40.00", new Date(t3));
        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(o1, o2, o3, o4));
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response resp = resource.getOrderHistory(headers, null, null, formatted(t2));
        assertEquals(200, resp.getStatus());
        Set<?> result = (Set<?>) resp.getEntity();
        assertEquals(2, result.size());
        assertTrue(result.contains(o3));
        assertTrue(result.contains(o4));

        resp = resource.getOrderHistory(headers, null, null, formatted(t3 + 1000));
        assertEquals(200, resp.getStatus());
        result = (Set<?>) resp.getEntity();
        assertEquals(0, result.size());
    }

    @Test
    public void getOrderHistoryWithInvalidSinceReturns400() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", null);

        for (String invalid : new String[] {"not a date", "2024-01-01", "2024-01-01 12:00:00", "", "   "}) {
            Response resp = resource.getOrderHistory(headers, null, null, invalid);
            assertEquals("Expected 400 for since: " + invalid, 400, resp.getStatus());
        }
    }

    @Test
    public void getOrderHistoryFiltersWithMultipleParametersAllMustMatch() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        long t1 = 1_600_000_000_000L;
        long t2 = 1_650_000_000_000L;
        Order o1 = orderWith(1, Order.Status.SUBMITTED, "50.00", new Date(t1));
        Order o2 = orderWith(2, Order.Status.SUBMITTED, "100.00", new Date(t2));
        Order o3 = orderWith(3, Order.Status.CLOSED, "150.00", new Date(t2));
        Order o4 = orderWith(4, Order.Status.SUBMITTED, "20.00", new Date(t2));
        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(o1, o2, o3, o4));
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response resp = resource.getOrderHistory(headers, "SUBMITTED", "50.00", formatted(t2));
        assertEquals(200, resp.getStatus());
        Set<?> result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o2));
    }

    @Test
    public void getOrderHistoryMultipleFiltersWithOneInvalidReturns400() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", null);

        Response resp = resource.getOrderHistory(headers, "INVALID", "50.00", formatted(1_600_000_000_000L));
        assertEquals(400, resp.getStatus());

        resp = resource.getOrderHistory(headers, "OPEN", "not-a-number", formatted(1_600_000_000_000L));
        assertEquals(400, resp.getStatus());

        resp = resource.getOrderHistory(headers, "OPEN", "50.00", "invalid-date");
        assertEquals(400, resp.getStatus());
    }

    @Test
    public void getOrderHistoryAnswers304BeforeFilteringWhenClientCopyIsCurrent() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", formatted(last.getTime()));

        Response resp = resource.getOrderHistory(headers, "INVALID", "invalid", "invalid");
        assertEquals(304, resp.getStatus());
        verify(services, never()).loadCustomerHistory();

        resp = resource.getOrderHistory(headers, "OPEN", "50.00", formatted(last.getTime()));
        assertEquals(304, resp.getStatus());
    }

    @Test
    public void getOrderHistoryAppliesFiltersWhenClientCopyIsOlder() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order o1 = orderWith(1, Order.Status.OPEN, "10.00", null);
        Order o2 = orderWith(2, Order.Status.CLOSED, "50.00", new Date(1_650_000_000_000L));
        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(o1, o2));
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", formatted(last.getTime() - 5000));

        Response resp = resource.getOrderHistory(headers, "CLOSED", "30.00", null);
        assertEquals(200, resp.getStatus());
        Set<?> result = (Set<?>) resp.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(o2));
        assertEquals(last, resp.getMetadata().getFirst("Last-Modified"));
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
        assertEquals(Arrays.asList("name", "description", "businessPartner", "volumeDiscount", "addressLine1",
                "addressLine2", "city", "state", "country", "zip"), fieldNames(data));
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
        assertEquals(Arrays.asList("name", "frequentCustomer", "householdSize", "addressLine1", "addressLine2",
                "city", "state", "country", "zip"), fieldNames(data));
        JSONObject size = (JSONObject) ((JSONArray) data.get("formData")).get(2);
        assertEquals("number", size.get("type"));
        assertEquals("true", size.get("required"));
        assertEquals("{min:1,max:10,places:0}", size.get("constraints"));
    }

    @Test
    public void getCustomerFormMetaListsTheAddressFieldsForBothCustomerTypes() throws Exception {
        String[] names = {"addressLine1", "addressLine2", "city", "state", "country", "zip"};
        String[] labels = {"Address Line 1", "Address Line 2", "City", "State", "Country", "Zip"};
        boolean[] required = {true, false, true, false, true, true};
        for (AbstractCustomer customer : new AbstractCustomer[] {new BusinessCustomer(), new ResidentialCustomer()}) {
            when(services.loadCustomer()).thenReturn(customer);
            JSONArray groups = (JSONArray) ((JSONObject) resource.getCustomerFormMeta().getEntity()).get("formData");
            int first = groups.size() - 6;
            for (int i = 0; i < 6; i++) {
                JSONObject field = (JSONObject) groups.get(first + i);
                assertEquals(names[i], field.get("name"));
                assertEquals(labels[i], field.get("label"));
                assertEquals("text", field.get("type"));
                assertEquals(required[i] ? "true" : null, field.get("required"));
            }
        }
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
        doThrow(new ClassCastException()).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    @Test
    public void updateInfoMapsInvalidInputToBadRequest() throws Exception {
        HashMap<String, Object> info = new HashMap<String, Object>();
        doThrow(new IllegalArgumentException("bad")).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }
}
