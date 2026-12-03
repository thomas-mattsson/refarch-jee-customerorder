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
import java.text.SimpleDateFormat;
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
    public void removeLineItemWithoutQuantityUsesTheServiceCallWithoutQuantity() throws Exception {
        when(services.removeLineItem(3, 5L)).thenReturn(order(6));
        header("If-Match", "5");
        assertEquals(200, resource.removeLineItem(3, headers, null).getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityOfZeroOrLessOrNotANumberIsBadRequest() throws Exception {
        header("If-Match", "5");
        for (String quantity : new String[] {"0", "-2", "abc", ""}) {
            try {
                resource.removeLineItem(3, headers, quantity);
                fail(quantity);
            } catch (WebApplicationException e) {
                assertEquals(quantity, 400, statusOf(e));
            }
        }
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityButWithoutIfMatchIsPreconditionFailed() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.removeLineItem(3, headers, "2").getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityMapsServiceExceptionsToStatusCodes() throws Exception {
        header("If-Match", "5");
        Object[][] cases = {
            {new InvalidQuantityException(), 400},
            {new ProductDoesNotExistException(), 404},
            {new OrderModifiedException(), 412},
            {new NoLineItemsException(), 500},
        };
        for (Object[] c : cases) {
            doThrow((Throwable) c[0]).when(services).removeLineItem(3, 5L, 2L);
            try {
                resource.removeLineItem(3, headers, "2");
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
            {new InvalidQuantityException("order total is less than the minimum"), 400},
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

        Response response = resource.getOrderHistory(headers, null, null, null);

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
        assertEquals(200, resource.getOrderHistory(headers, null, null, null).getStatus());
    }

    @Test
    public void getOrderHistoryIsNotModifiedWhenTheClientCopyIsAsNewAsTheServerOrNewer() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        for (long client : new long[] {last.getTime(), last.getTime() + 5000}) {
            header("If-Modified-Since", formatted(client));
            assertEquals(304, resource.getOrderHistory(headers, null, null, null).getStatus());
        }
        verify(services, never()).loadCustomerHistory();
    }

    @Test
    public void getOrderHistoryMapsErrorsToStatusCodes() throws Exception {
        header("If-Modified-Since", null);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomerHistory();
        try {
            resource.getOrderHistory(headers, null, null, null);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).loadCustomerHistory();
        try {
            resource.getOrderHistory(headers, null, null, null);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
        header("If-Modified-Since", "not a date");
        try {
            resource.getOrderHistory(headers, null, null, null);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }

    // --------------------------------------------------------------------- getOrderHistory filters

    private Order orderWith(Order.Status status, String total, String submittedTime) throws Exception {
        Order o = new Order();
        o.setStatus(status);
        if (total != null) o.setTotal(new java.math.BigDecimal(total));
        if (submittedTime != null)
            o.setSubmittedTime(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").parse(submittedTime));
        return o;
    }

    private Set<Order> historyOf(Order... orders) {
        Set<Order> s = new HashSet<Order>(Arrays.asList(orders));
        return s;
    }

    private Response getHistory(String status, String minTotal, String since) throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", null);
        return resource.getOrderHistory(headers, status, minTotal, since);
    }

    @Test
    public void filterByStatusReturnsOnlyOrdersWithThatStatus() throws Exception {
        Order open = orderWith(Order.Status.OPEN, "10.00", null);
        Order submitted = orderWith(Order.Status.SUBMITTED, "20.00", "2024-01-15 10:00:00.000");
        when(services.loadCustomerHistory()).thenReturn(historyOf(open, submitted));

        Response response = getHistory("OPEN", null, null);

        assertEquals(200, response.getStatus());
        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(open));
    }

    @Test
    public void filterByStatusIsCaseInsensitive() throws Exception {
        Order closed = orderWith(Order.Status.CLOSED, null, null);
        when(services.loadCustomerHistory()).thenReturn(historyOf(closed));

        assertEquals(200, getHistory("closed", null, null).getStatus());
        assertEquals(200, getHistory("Closed", null, null).getStatus());
        assertEquals(200, getHistory("CLOSED", null, null).getStatus());
    }

    @Test
    public void filterByStatusWithUnknownValueReturns400() throws Exception {
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        try {
            getHistory("UNKNOWN", null, null);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void filterByMinTotalReturnsOnlyOrdersAtOrAboveTheThreshold() throws Exception {
        Order cheap = orderWith(Order.Status.OPEN, "5.00", null);
        Order expensive = orderWith(Order.Status.OPEN, "100.00", null);
        when(services.loadCustomerHistory()).thenReturn(historyOf(cheap, expensive));

        Response response = getHistory(null, "50.00", null);

        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(expensive));
    }

    @Test
    public void filterByMinTotalIncludesOrdersEqualToTheThreshold() throws Exception {
        Order exact = orderWith(Order.Status.OPEN, "50.00", null);
        when(services.loadCustomerHistory()).thenReturn(historyOf(exact));

        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) getHistory(null, "50.00", null).getEntity();
        assertEquals(1, result.size());
    }

    @Test
    public void filterByMinTotalWithNonNumericValueReturns400() throws Exception {
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        try {
            getHistory(null, "abc", null);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void filterBySinceReturnsOnlyOrdersSubmittedAtOrAfterThatTime() throws Exception {
        Order old = orderWith(Order.Status.SUBMITTED, null, "2024-01-01 00:00:00.000");
        Order recent = orderWith(Order.Status.SUBMITTED, null, "2024-06-01 00:00:00.000");
        when(services.loadCustomerHistory()).thenReturn(historyOf(old, recent));

        Response response = getHistory(null, null, "2024-03-01 00:00:00.000");

        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(recent));
    }

    @Test
    public void filterBySinceIncludesOrdersSubmittedExactlyAtThatTime() throws Exception {
        Order exact = orderWith(Order.Status.SUBMITTED, null, "2024-03-01 00:00:00.000");
        when(services.loadCustomerHistory()).thenReturn(historyOf(exact));

        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) getHistory(null, null, "2024-03-01 00:00:00.000").getEntity();
        assertEquals(1, result.size());
    }

    @Test
    public void filterBySinceExcludesOrdersNeverSubmitted() throws Exception {
        Order open = orderWith(Order.Status.OPEN, null, null);
        when(services.loadCustomerHistory()).thenReturn(historyOf(open));

        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) getHistory(null, null, "2024-01-01 00:00:00.000").getEntity();
        assertEquals(0, result.size());
    }

    @Test
    public void filterBySinceWithUnparsableDateReturns400() throws Exception {
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        try {
            getHistory(null, null, "not-a-date");
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void multipleFiltersAreAndedTogether() throws Exception {
        Order match = orderWith(Order.Status.SUBMITTED, "100.00", "2024-06-01 00:00:00.000");
        Order wrongStatus = orderWith(Order.Status.OPEN, "100.00", "2024-06-01 00:00:00.000");
        Order tooLow = orderWith(Order.Status.SUBMITTED, "5.00", "2024-06-01 00:00:00.000");
        Order tooOld = orderWith(Order.Status.SUBMITTED, "100.00", "2024-01-01 00:00:00.000");
        when(services.loadCustomerHistory()).thenReturn(historyOf(match, wrongStatus, tooLow, tooOld));

        Response response = getHistory("SUBMITTED", "50.00", "2024-03-01 00:00:00.000");

        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(match));
    }

    @Test
    public void ifModifiedSince304IsReturnedBeforeFilteringIsApplied() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", formatted(last.getTime()));

        Response response = resource.getOrderHistory(headers, "OPEN", "50.00", "2024-01-01 00:00:00.000");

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

    private void assertAddressFields(JSONObject data) {
        JSONArray groups = (JSONArray) data.get("formData");
        String[] names = {"addressLine1", "addressLine2", "city", "state", "country", "zip"};
        String[] labels = {"Address Line 1", "Address Line 2", "City", "State", "Country", "Zip"};
        boolean[] required = {true, false, true, false, true, true};
        int first = groups.size() - 6;
        for (int i = 0; i < 6; i++) {
            JSONObject f = (JSONObject) groups.get(first + i);
            assertEquals(names[i], f.get("name"));
            assertEquals(labels[i], f.get("label"));
            assertEquals("text", f.get("type"));
            assertEquals(required[i] ? "true" : null, f.get("required"));
        }
    }

    @Test
    public void getCustomerFormMetaEndsWithTheAddressFieldsForBothTypes() throws Exception {
        when(services.loadCustomer()).thenReturn(new BusinessCustomer());
        JSONObject business = (JSONObject) resource.getCustomerFormMeta().getEntity();
        assertEquals(10, ((JSONArray) business.get("formData")).size());
        assertAddressFields(business);
        when(services.loadCustomer()).thenReturn(new ResidentialCustomer());
        JSONObject residential = (JSONObject) resource.getCustomerFormMeta().getEntity();
        assertEquals(9, ((JSONArray) residential.get("formData")).size());
        assertAddressFields(residential);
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

    @Test
    public void invalidAddressAndInfoAreMappedToBadRequest() throws Exception {
        Address address = new Address();
        doThrow(new IllegalArgumentException("city is required")).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
        HashMap<String, Object> info = new HashMap<String, Object>();
        doThrow(new IllegalArgumentException("bad type")).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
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

    // --------------------------------------------------------------------------------- getOrderSummary

    private LineItem createLineItem(int productId, String name, long quantity, String unitPrice, String amount) {
        LineItem li = new LineItem();
        li.setProductId(productId);
        li.setQuantity(quantity);
        if (amount != null) li.setAmount(new BigDecimal(amount));
        Product p = new Product();
        p.setProductId(productId);
        p.setName(name);
        if (unitPrice != null) p.setPrice(new BigDecimal(unitPrice));
        li.setProduct(p);
        return li;
    }

    @Test
    public void getOrderSummaryReturnsFullOrderSummaryForSubmittedOrder() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Alice");
        Address address = new Address();
        address.setCity("Rome");
        address.setCountry("Italy");
        customer.setAddress(address);

        Order order = new Order();
        order.setOrderId(42);
        order.setStatus(Order.Status.SUBMITTED);
        order.setTotal(new BigDecimal("150.00"));
        order.setSubmittedTime(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").parse("2024-05-10 14:30:00.000"));

        LineItem item1 = createLineItem(10, "Widget B", 3, "20.00", "60.00");
        LineItem item2 = createLineItem(5, "Widget A", 2, "45.00", "90.00");
        order.setLineitems(new HashSet<LineItem>(Arrays.asList(item1, item2)));

        customer.setOrders(new HashSet<Order>(Arrays.asList(order)));
        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(42);
        assertEquals(200, response.getStatus());

        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(42, summary.get("orderId"));
        assertEquals("SUBMITTED", summary.get("status"));
        assertEquals(new BigDecimal("150.00"), summary.get("total"));
        assertEquals("2024-05-10 14:30:00.000", summary.get("submittedTime"));
        assertEquals(2, summary.get("lineCount"));
        assertEquals(5L, summary.get("itemCount"));

        JSONObject customerObj = (JSONObject) summary.get("customer");
        assertEquals("Alice", customerObj.get("name"));
        assertEquals("Rome", customerObj.get("city"));
        assertEquals("Italy", customerObj.get("country"));

        JSONArray lines = (JSONArray) summary.get("lines");
        assertEquals(2, lines.size());
        JSONObject line0 = (JSONObject) lines.get(0);
        assertEquals(5, line0.get("productId"));
        assertEquals("Widget A", line0.get("name"));
        assertEquals(2L, line0.get("quantity"));
        assertEquals(new BigDecimal("45.00"), line0.get("unitPrice"));
        assertEquals(new BigDecimal("90.00"), line0.get("amount"));

        JSONObject line1 = (JSONObject) lines.get(1);
        assertEquals(10, line1.get("productId"));
        assertEquals("Widget B", line1.get("name"));
        assertEquals(3L, line1.get("quantity"));
        assertEquals(new BigDecimal("20.00"), line1.get("unitPrice"));
        assertEquals(new BigDecimal("60.00"), line1.get("amount"));
    }

    @Test
    public void getOrderSummaryReturnsSummaryForOpenOrderWithoutSubmittedTime() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Bob");

        Order openOrder = new Order();
        openOrder.setOrderId(100);
        openOrder.setStatus(Order.Status.OPEN);
        openOrder.setTotal(new BigDecimal("25.00"));
        openOrder.setSubmittedTime(null);

        LineItem item = createLineItem(3, "Item C", 1, "25.00", "25.00");
        openOrder.setLineitems(new HashSet<LineItem>(Arrays.asList(item)));
        customer.setOpenOrder(openOrder);

        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(100);
        assertEquals(200, response.getStatus());

        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(100, summary.get("orderId"));
        assertEquals("OPEN", summary.get("status"));
        assertEquals(new BigDecimal("25.00"), summary.get("total"));
        assertNull(summary.get("submittedTime"));
        assertEquals(1, summary.get("lineCount"));
        assertEquals(1L, summary.get("itemCount"));

        JSONObject customerObj = (JSONObject) summary.get("customer");
        assertEquals("Bob", customerObj.get("name"));
        assertNull(customerObj.get("city"));
        assertNull(customerObj.get("country"));
    }

    @Test
    public void getOrderSummaryWithEmptyLineItems() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Carol");

        Order order = new Order();
        order.setOrderId(200);
        order.setStatus(Order.Status.OPEN);
        order.setTotal(BigDecimal.ZERO);
        order.setLineitems(null);
        customer.setOrders(new HashSet<Order>(Arrays.asList(order)));

        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(200);
        assertEquals(200, response.getStatus());

        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(0, summary.get("lineCount"));
        assertEquals(0L, summary.get("itemCount"));
        JSONArray lines = (JSONArray) summary.get("lines");
        assertEquals(0, lines.size());
    }

    @Test
    public void getOrderSummaryReturns404WhenOrderNotFound() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setOrders(new HashSet<Order>());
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
            resource.getOrderSummary(1);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
    }

    @Test
    public void getOrderSummaryReturns500OnPersistenceError() throws Exception {
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        try {
            resource.getOrderSummary(1);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
    }
}
