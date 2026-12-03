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
import javax.ws.rs.core.MultivaluedMap;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.UriInfo;

import org.junit.Before;
import org.junit.Test;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.BusinessCustomer;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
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
    private UriInfo uriInfo;

    @Before
    public void setUp() {
        resource = new CustomerOrderResource();
        services = mock(CustomerOrderServices.class);
        resource.customerOrderServices = services;
        headers = mock(HttpHeaders.class);
        uriInfo = mock(UriInfo.class);
        resource.uriInfo = uriInfo;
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
        when(services.removeLineItem(3, null, 5L)).thenReturn(result);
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
            doThrow((Throwable) c[0]).when(services).removeLineItem(3, null, 5L);
            try {
                resource.removeLineItem(3, headers);
                fail("expected " + c[0]);
            } catch (WebApplicationException e) {
                assertEquals(c[0].getClass().getSimpleName(), c[1], statusOf(e));
            }
        }
    }

    @Test
    public void removeLineItemWithZeroOrNegativeQuantityReturnsBadRequest() throws Exception {
        header("If-Match", "5");
        for (String bad : new String[] {"0", "-1", "-10"}) {
            setQuantityQueryParam(bad);
            assertEquals(400, resource.removeLineItem(3, headers).getStatus());
        }
        verify(services, never()).removeLineItem(anyInt(), any(), anyLong());
    }

    @Test
    public void removeLineItemWithValidQuantityCallsServiceWithQuantity() throws Exception {
        setQuantityQueryParam("2");
        header("If-Match", "5");
        Order result = order(6);
        when(services.removeLineItem(3, 2L, 5L)).thenReturn(result);

        Response response = resource.removeLineItem(3, headers);

        assertEquals(200, response.getStatus());
        assertSame(result, response.getEntity());
        assertEquals(6L, response.getMetadata().getFirst("ETag"));
        verify(services).removeLineItem(3, 2L, 5L);
    }

    @Test
    public void removeLineItemMapsInvalidQuantityExceptionToBadRequest() throws Exception {
        header("If-Match", "5");
        doThrow(new InvalidQuantityException()).when(services).removeLineItem(3, null, 5L);
        try {
            resource.removeLineItem(3, headers);
            fail("expected 400");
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
            {new InvalidOrderException("rejected"), 400},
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

    private Order createOrder(Order.Status status, String total, String submittedTime) throws Exception {
        Order o = new Order();
        o.setStatus(status);
        if (total != null) {
            o.setTotal(new BigDecimal(total));
        }
        if (submittedTime != null) {
            o.setSubmittedTime(new SimpleDateFormat(FORMAT).parse(submittedTime));
        }
        return o;
    }

    private void setQuantityQueryParam(String quantity) {
        MultivaluedMap<String, String> map = mock(MultivaluedMap.class);
        when(map.getFirst("quantity")).thenReturn(quantity);
        when(uriInfo.getQueryParameters()).thenReturn(map);
    }

    private void setQueryParams(String status, String minTotal, String since) {
        MultivaluedMap<String, String> map = mock(MultivaluedMap.class);
        when(map.getFirst("status")).thenReturn(status);
        when(map.getFirst("minTotal")).thenReturn(minTotal);
        when(map.getFirst("since")).thenReturn(since);
        when(uriInfo.getQueryParameters()).thenReturn(map);
    }

    @Test
    public void getOrderHistoryFiltersByStatusCaseInsensitive() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order open = createOrder(Order.Status.OPEN, "10.00", null);
        Order closed = createOrder(Order.Status.CLOSED, "20.00", null);
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>(Arrays.asList(open, closed)));

        setQueryParams("open", null, null);
        Response response = resource.getOrderHistory(headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(open));
    }

    @Test
    public void getOrderHistoryWithInvalidStatusReturnsBadRequest() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        setQueryParams("UNKNOWN_STATUS", null, null);
        try {
            resource.getOrderHistory(headers);
            fail("expected 400 Bad Request");
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryFiltersByMinTotal() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order cheap = createOrder(Order.Status.CLOSED, "49.99", null);
        Order exact = createOrder(Order.Status.CLOSED, "50.00", null);
        Order pricey = createOrder(Order.Status.CLOSED, "100.00", null);
        Order noTotal = createOrder(Order.Status.CLOSED, null, null);
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>(Arrays.asList(cheap, exact, pricey, noTotal)));

        setQueryParams(null, "50.00", null);
        Response response = resource.getOrderHistory(headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(2, result.size());
        assertTrue(result.contains(exact));
        assertTrue(result.contains(pricey));
    }

    @Test
    public void getOrderHistoryWithInvalidMinTotalReturnsBadRequest() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        setQueryParams(null, "not-a-number", null);
        try {
            resource.getOrderHistory(headers);
            fail("expected 400 Bad Request");
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryFiltersBySince() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order before = createOrder(Order.Status.SUBMITTED, "10.00", "2023-01-01 10:00:00.000");
        Order exact = createOrder(Order.Status.SUBMITTED, "10.00", "2023-01-01 12:00:00.000");
        Order after = createOrder(Order.Status.SUBMITTED, "10.00", "2023-01-01 14:00:00.000");
        Order neverSubmitted = createOrder(Order.Status.OPEN, "10.00", null);
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>(Arrays.asList(before, exact, after, neverSubmitted)));

        setQueryParams(null, null, "2023-01-01 12:00:00.000");
        Response response = resource.getOrderHistory(headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(2, result.size());
        assertTrue(result.contains(exact));
        assertTrue(result.contains(after));
    }

    @Test
    public void getOrderHistoryWithInvalidSinceReturnsBadRequest() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>());
        setQueryParams(null, null, "bad-date-format");
        try {
            resource.getOrderHistory(headers);
            fail("expected 400 Bad Request");
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void getOrderHistoryWithMultipleFiltersMatchesAll() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        Order match = createOrder(Order.Status.SUBMITTED, "100.00", "2023-05-01 12:00:00.000");
        Order wrongStatus = createOrder(Order.Status.OPEN, "100.00", "2023-05-01 12:00:00.000");
        Order wrongTotal = createOrder(Order.Status.SUBMITTED, "50.00", "2023-05-01 12:00:00.000");
        Order wrongDate = createOrder(Order.Status.SUBMITTED, "100.00", "2023-04-01 12:00:00.000");
        when(services.loadCustomerHistory()).thenReturn(new HashSet<Order>(Arrays.asList(match, wrongStatus, wrongTotal, wrongDate)));

        setQueryParams("SUBMITTED", "75.00", "2023-05-01 00:00:00.000");
        Response response = resource.getOrderHistory(headers);
        assertEquals(200, response.getStatus());
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(match));
    }

    @Test
    public void getOrderHistoryReturnsNotModifiedBeforeFilteringWhenClientCopyIsCurrent() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", formatted(last.getTime()));
        setQueryParams("INVALID_STATUS", "invalid_number", "invalid_date");

        Response response = resource.getOrderHistory(headers);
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

    private void assertAddressFields(JSONObject data, int first) {
        JSONArray groups = (JSONArray) data.get("formData");
        String[] names = {"addressLine1", "addressLine2", "city", "state", "country", "zip"};
        String[] labels = {"Address Line 1", "Address Line 2", "City", "State", "Country", "Zip"};
        boolean[] required = {true, false, true, false, true, true};
        for (int i = 0; i < names.length; i++) {
            JSONObject field = (JSONObject) groups.get(first + i);
            assertEquals(names[i], field.get("name"));
            assertEquals(labels[i], field.get("label"));
            assertEquals("text", field.get("type"));
            assertEquals(required[i] ? "true" : null, field.get("required"));
        }
    }

    @Test
    public void getCustomerFormMetaListsTheAddressFieldsLastForBothCustomerTypes() throws Exception {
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

    @Test
    public void updateAddressMapsInvalidInputToBadRequest() throws Exception {
        Address address = new Address();
        doThrow(new IllegalArgumentException("bad")).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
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
}
