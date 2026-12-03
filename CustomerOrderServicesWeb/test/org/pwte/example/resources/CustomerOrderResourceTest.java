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

        Response response = resource.removeLineItem(3, "2", headers);

        assertEquals(200, response.getStatus());
        assertSame(result, response.getEntity());
        assertEquals(6L, response.getMetadata().getFirst("ETag"));
        verify(services, never()).removeLineItem(anyInt(), anyLong());
    }

    @Test
    public void removeLineItemWithoutAQuantityUsesTheServiceCallWithoutQuantity() throws Exception {
        when(services.removeLineItem(3, 5L)).thenReturn(order(6));
        header("If-Match", "5");
        assertEquals(200, resource.removeLineItem(3, null, headers).getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityOfZeroOrLessOrNoNumberIsBadRequest() throws Exception {
        header("If-Match", "5");
        for (String quantity : new String[] {"0", "-2", "abc", ""}) {
            try {
                resource.removeLineItem(3, quantity, headers);
                fail("quantity " + quantity);
            } catch (WebApplicationException e) {
                assertEquals(quantity, 400, statusOf(e));
            }
        }
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityWithoutIfMatchIsPreconditionFailed() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.removeLineItem(3, "2", headers).getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityMapsServiceExceptionsToStatusCodes() throws Exception {
        header("If-Match", "5");
        Object[][] cases = {
            {new CustomerDoesNotExistException(), 404},
            {new ProductDoesNotExistException(), 404},
            {new OrderModifiedException(), 412},
            {new InvalidQuantityException(), 400},
            {new NoLineItemsException(), 500},
        };
        for (Object[] c : cases) {
            doThrow((Throwable) c[0]).when(services).removeLineItem(3, 5L, 2L);
            try {
                resource.removeLineItem(3, "2", headers);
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
    public void submitOrderMapsARejectedOrderToBadRequestWithTheReason() throws Exception {
        header("If-Match", "9");
        doThrow(new InvalidQuantityException("The order total is less than the minimum")).when(services).submit(9L);
        try {
            resource.submitOrder(headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
            assertEquals("The order total is less than the minimum", e.getResponse().getEntity());
        }
    }

    @Test
    public void submitOrderMapsServiceExceptionsToStatusCodes() throws Exception {
        header("If-Match", "9");
        Object[][] cases = {
            {new CustomerDoesNotExistException(), 404},
            {new OrderModifiedException(), 412},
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
    // ------------------------------------------------------------------------- getOrderHistory filters

    private Order historyOrder(int id, Order.Status status, String total, Long submitted) {
        Order order = order(1);
        order.setOrderId(id);
        order.setStatus(status);
        order.setTotal(total == null ? null : new java.math.BigDecimal(total));
        order.setSubmittedTime(submitted == null ? null : new Date(submitted));
        return order;
    }

    private static final long T = 1_700_000_000_000L;

    private Set<Order> filtered(String status, String minTotal, String since) throws Exception {
        Set<Order> all = new java.util.LinkedHashSet<Order>();
        all.add(historyOrder(1, Order.Status.OPEN, "10.00", null));
        all.add(historyOrder(2, Order.Status.SUBMITTED, "99.99", T));
        all.add(historyOrder(3, Order.Status.SHIPPED, "100", T + 1000));
        all.add(historyOrder(4, Order.Status.CLOSED, "250.50", T - 1000));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date(T));
        when(services.loadCustomerHistory()).thenReturn(all);
        header("If-Modified-Since", null);
        Response response = resource.getOrderHistory(headers, status, minTotal, since);
        assertEquals(200, response.getStatus());
        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) response.getEntity();
        return result;
    }

    private static List<Integer> ids(Set<Order> orders) {
        java.util.ArrayList<Integer> ids = new java.util.ArrayList<Integer>();
        for (Order o : orders) {
            ids.add(o.getOrderId());
        }
        return ids;
    }

    private void assertBadRequest(String status, String minTotal, String since) throws Exception {
        header("If-Modified-Since", null);
        try {
            resource.getOrderHistory(headers, status, minTotal, since);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void historyWithoutFiltersReturnsAllOrders() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3, 4), ids(filtered(null, null, null)));
    }

    @Test
    public void historyFiltersByStatusIgnoringCase() throws Exception {
        assertEquals(Arrays.asList(3), ids(filtered("SHIPPED", null, null)));
        assertEquals(Arrays.asList(2), ids(filtered("submitted", null, null)));
    }

    @Test
    public void historyFiltersByMinimumTotalInclusive() throws Exception {
        assertEquals(Arrays.asList(3, 4), ids(filtered(null, "100", null)));
        assertEquals(Arrays.asList(2, 3, 4), ids(filtered(null, "99.99", null)));
    }

    @Test
    public void historyFiltersBySubmitTimeInclusiveAndSkipsUnsubmittedOrders() throws Exception {
        assertEquals(Arrays.asList(2, 3), ids(filtered(null, null, formatted(T))));
    }

    @Test
    public void historyCombinesFilters() throws Exception {
        assertEquals(Arrays.asList(3), ids(filtered("shipped", "50", formatted(T))));
        assertTrue(filtered("OPEN", "50", null).isEmpty());
    }

    @Test
    public void historyRejectsUnreadableFiltersWithBadRequest() throws Exception {
        assertBadRequest("PENDING", null, null);
        assertBadRequest(null, "abc", null);
        assertBadRequest(null, null, "yesterday");
        assertBadRequest(null, null, formatted(T) + "xyz");
        assertBadRequest("OPEN", "1", "bad");
    }

    @Test
    public void historyIsNotModifiedBeforeFiltering() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date(T));
        header("If-Modified-Since", formatted(T));
        assertEquals(304, resource.getOrderHistory(headers, "OPEN", "1", formatted(T)).getStatus());
        verify(services, never()).loadCustomerHistory();
    }

    @Test
    public void historyFiltersApplyWhenTheClientCopyIsOlder() throws Exception {
        Set<Order> all = new HashSet<Order>();
        all.add(historyOrder(1, Order.Status.OPEN, "10", null));
        all.add(historyOrder(2, Order.Status.CLOSED, "10", null));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date(T));
        when(services.loadCustomerHistory()).thenReturn(all);
        header("If-Modified-Since", formatted(T - 5000));
        Response response = resource.getOrderHistory(headers, "closed", null, null);
        assertEquals(200, response.getStatus());
        assertEquals(new Date(T), response.getMetadata().getFirst("Last-Modified"));
        @SuppressWarnings("unchecked")
        Set<Order> result = (Set<Order>) response.getEntity();
        assertEquals(Arrays.asList(2), ids(result));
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
        String[] names = {"addressLine1", "addressLine2", "city", "state", "country", "zip"};
        String[] labels = {"Address Line 1", "Address Line 2", "City", "State", "Country", "Zip"};
        boolean[] required = {true, false, true, false, true, true};
        JSONArray groups = (JSONArray) data.get("formData");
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
    public void updateInfoMapsAnInvalidInputToBadRequest() throws Exception {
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
    public void updateAddressMapsAnInvalidAddressToBadRequest() throws Exception {
        Address address = new Address();
        doThrow(new IllegalArgumentException("city is missing or blank")).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }
}
