package org.pwte.example.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
    public void updateAddressMapsAValidationErrorToBadRequest() throws Exception {
        Address address = new Address();
        doThrow(new IllegalArgumentException("city is required")).when(services).updateAddress(address);
        try {
            resource.updateAddress(address);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
        }
    }

    @Test
    public void updateInfoMapsAValidationErrorToBadRequest() throws Exception {
        HashMap<String, Object> info = new HashMap<String, Object>();
        doThrow(new IllegalArgumentException("bad type")).when(services).updateInfo(info);
        try {
            resource.updateInfo(info);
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

        Response response = resource.removeLineItem(3, 2, headers);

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
    public void removeLineItemWithAQuantityOfZeroOrLessIsBadRequestAndDoesNotCallTheService() throws Exception {
        header("If-Match", "5");
        for (int quantity : new int[] {0, -1}) {
            try {
                resource.removeLineItem(3, quantity, headers);
                fail("expected 400 for quantity " + quantity);
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
        }
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
        verify(services, never()).removeLineItem(anyInt(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityButWithoutIfMatchIsPreconditionFailed() throws Exception {
        header("If-Match", null);
        assertEquals(412, resource.removeLineItem(3, 2, headers).getStatus());
        verify(services, never()).removeLineItem(anyInt(), anyLong(), anyLong());
    }

    @Test
    public void removeLineItemWithAQuantityMapsServiceExceptionsToStatusCodes() throws Exception {
        header("If-Match", "5");
        Object[][] cases = {
            {new CustomerDoesNotExistException(), 404},
            {new ProductDoesNotExistException(), 404},
            {new InvalidQuantityException(), 400},
            {new OrderModifiedException(), 412},
            {new NoLineItemsException(), 500},
        };
        for (Object[] c : cases) {
            doThrow((Throwable) c[0]).when(services).removeLineItem(3, 5L, 2L);
            try {
                resource.removeLineItem(3, 2, headers);
                fail("expected " + c[0]);
            } catch (WebApplicationException e) {
                assertEquals(c[0].getClass().getSimpleName(), c[1], statusOf(e));
            }
        }
    }

    // ------------------------------------------------------------------------------------ submitOrder

    @Test
    public void submitOrderMapsARejectedOrderToBadRequestWithTheMessage() throws Exception {
        header("If-Match", "9");
        doThrow(new OrderNotSubmittableException("too small")).when(services).submit(9L);
        try {
            resource.submitOrder(headers);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(400, statusOf(e));
            assertEquals("too small", e.getResponse().getEntity());
        }
    }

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
    public void getOrderHistoryFiltersByStatusCaseInsensitively() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        Order openOrder = order(1);
        openOrder.setStatus(Order.Status.OPEN);
        Order submittedOrder = order(2);
        submittedOrder.setStatus(Order.Status.SUBMITTED);
        Order shippedOrder = order(3);
        shippedOrder.setStatus(Order.Status.SHIPPED);
        Order closedOrder = order(4);
        closedOrder.setStatus(Order.Status.CLOSED);

        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(openOrder, submittedOrder, shippedOrder, closedOrder));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response responseUpper = resource.getOrderHistory("OPEN", null, null, headers);
        assertEquals(200, responseUpper.getStatus());
        Set<?> resultUpper = (Set<?>) responseUpper.getEntity();
        assertEquals(1, resultUpper.size());
        assertTrue(resultUpper.contains(openOrder));

        Response responseLower = resource.getOrderHistory("submitted", null, null, headers);
        assertEquals(200, responseLower.getStatus());
        Set<?> resultLower = (Set<?>) responseLower.getEntity();
        assertEquals(1, resultLower.size());
        assertTrue(resultLower.contains(submittedOrder));

        Response responseMixed = resource.getOrderHistory("Shipped", null, null, headers);
        assertEquals(200, responseMixed.getStatus());
        Set<?> resultMixed = (Set<?>) responseMixed.getEntity();
        assertEquals(1, resultMixed.size());
        assertTrue(resultMixed.contains(shippedOrder));

        Response responseClosed = resource.getOrderHistory("CLOSED", null, null, headers);
        assertEquals(200, responseClosed.getStatus());
        Set<?> resultClosed = (Set<?>) responseClosed.getEntity();
        assertEquals(1, resultClosed.size());
        assertTrue(resultClosed.contains(closedOrder));
    }

    @Test
    public void getOrderHistoryWithInvalidStatusAnswers400() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        header("If-Modified-Since", null);

        for (String invalidStatus : new String[] {"INVALID", "PENDING", "", "CANCELLED", "123"}) {
            try {
                resource.getOrderHistory(invalidStatus, null, null, headers);
                fail("expected 400 for status: " + invalidStatus);
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
        }
    }

    @Test
    public void getOrderHistoryFiltersByMinTotal() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        Order order10 = order(1);
        order10.setTotal(new BigDecimal("10.00"));
        Order order25 = order(2);
        order25.setTotal(new BigDecimal("25.50"));
        Order order50 = order(3);
        order50.setTotal(new BigDecimal("50.00"));
        Order orderNoTotal = order(4);
        orderNoTotal.setTotal(null);

        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(order10, order25, order50, orderNoTotal));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response response = resource.getOrderHistory(null, "25.50", null, headers);
        assertEquals(200, response.getStatus());
        Set<?> result = (Set<?>) response.getEntity();
        assertEquals(2, result.size());
        assertTrue(result.contains(order25));
        assertTrue(result.contains(order50));

        Response responseHigh = resource.getOrderHistory(null, "100.00", null, headers);
        assertEquals(200, responseHigh.getStatus());
        Set<?> resultHigh = (Set<?>) responseHigh.getEntity();
        assertTrue(resultHigh.isEmpty());
    }

    @Test
    public void getOrderHistoryWithInvalidMinTotalAnswers400() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        header("If-Modified-Since", null);

        for (String invalidTotal : new String[] {"abc", "12.34.56", "", "five"}) {
            try {
                resource.getOrderHistory(null, invalidTotal, null, headers);
                fail("expected 400 for minTotal: " + invalidTotal);
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
        }
    }

    @Test
    public void getOrderHistoryFiltersBySinceAndExcludesUnsubmittedOrders() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        Date time1 = new Date(1_700_000_100_000L);
        Date time2 = new Date(1_700_000_200_000L);

        Order orderEarly = order(1);
        orderEarly.setSubmittedTime(time1);
        Order orderLate = order(2);
        orderLate.setSubmittedTime(time2);
        Order orderUnsubmitted = order(3);
        orderUnsubmitted.setSubmittedTime(null);

        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(orderEarly, orderLate, orderUnsubmitted));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response responseLate = resource.getOrderHistory(null, null, formatted(time2.getTime()), headers);
        assertEquals(200, responseLate.getStatus());
        Set<?> resultLate = (Set<?>) responseLate.getEntity();
        assertEquals(1, resultLate.size());
        assertTrue(resultLate.contains(orderLate));

        Response responseAllSubmitted = resource.getOrderHistory(null, null, formatted(time1.getTime()), headers);
        assertEquals(200, responseAllSubmitted.getStatus());
        Set<?> resultAllSubmitted = (Set<?>) responseAllSubmitted.getEntity();
        assertEquals(2, resultAllSubmitted.size());
        assertTrue(resultAllSubmitted.contains(orderEarly));
        assertTrue(resultAllSubmitted.contains(orderLate));
    }

    @Test
    public void getOrderHistoryWithInvalidSinceAnswers400() throws Exception {
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(new Date());
        header("If-Modified-Since", null);

        for (String invalidSince : new String[] {"not a date", "2023-01-01", "2023-01-01 12:00:00.000extra", ""}) {
            try {
                resource.getOrderHistory(null, null, invalidSince, headers);
                fail("expected 400 for since: " + invalidSince);
            } catch (WebApplicationException e) {
                assertEquals(400, statusOf(e));
            }
        }
    }

    @Test
    public void getOrderHistoryRequiresAllFiltersToMatchWhenSeveralAreProvided() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        Date sinceTime = new Date(1_700_000_100_000L);

        Order matching = order(1);
        matching.setStatus(Order.Status.SHIPPED);
        matching.setTotal(new BigDecimal("100.00"));
        matching.setSubmittedTime(sinceTime);

        Order wrongStatus = order(2);
        wrongStatus.setStatus(Order.Status.OPEN);
        wrongStatus.setTotal(new BigDecimal("100.00"));
        wrongStatus.setSubmittedTime(sinceTime);

        Order wrongTotal = order(3);
        wrongTotal.setStatus(Order.Status.SHIPPED);
        wrongTotal.setTotal(new BigDecimal("10.00"));
        wrongTotal.setSubmittedTime(sinceTime);

        Order wrongTime = order(4);
        wrongTime.setStatus(Order.Status.SHIPPED);
        wrongTime.setTotal(new BigDecimal("100.00"));
        wrongTime.setSubmittedTime(new Date(sinceTime.getTime() - 5000));

        Set<Order> allOrders = new HashSet<Order>(Arrays.asList(matching, wrongStatus, wrongTotal, wrongTime));
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        when(services.loadCustomerHistory()).thenReturn(allOrders);
        header("If-Modified-Since", null);

        Response response = resource.getOrderHistory("SHIPPED", "50.00", formatted(sinceTime.getTime()), headers);
        assertEquals(200, response.getStatus());
        Set<?> result = (Set<?>) response.getEntity();
        assertEquals(1, result.size());
        assertTrue(result.contains(matching));
    }

    @Test
    public void getOrderHistoryReturns304BeforeFilteringWhenClientCopyIsCurrent() throws Exception {
        Date last = new Date(1_700_000_000_000L);
        when(services.getOrderHistoryLastUpdatedTime()).thenReturn(last);
        header("If-Modified-Since", formatted(last.getTime()));

        Response response = resource.getOrderHistory("INVALID_STATUS", "not-a-number", "bad-date", headers);
        assertEquals(304, response.getStatus());
        verify(services, never()).loadCustomerHistory();
    }

    // ---------------------------------------------------------------------------------- getOrderSummary

    private LineItem summaryLine(Order order, int productId, String name, String price, long quantity, String amount) {
        org.pwte.example.domain.Product product = new org.pwte.example.domain.Product();
        product.setProductId(productId);
        product.setName(name);
        product.setPrice(new BigDecimal(price));
        LineItem item = new LineItem();
        item.setProductId(productId);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setAmount(new BigDecimal(amount));
        item.setOrder(order);
        Set<LineItem> items = order.getLineitems() == null ? new HashSet<LineItem>() : order.getLineitems();
        items.add(item);
        order.setLineitems(items);
        return item;
    }

    private Order summaryOrder(ResidentialCustomer customer, int orderId) {
        Order order = new Order();
        order.setOrderId(orderId);
        order.setStatus(Order.Status.SUBMITTED);
        order.setTotal(new BigDecimal("45.00"));
        order.setCustomer(customer);
        Set<Order> orders = customer.getOrders() == null ? new HashSet<Order>() : customer.getOrders();
        orders.add(order);
        customer.setOrders(orders);
        return order;
    }

    @Test
    public void getOrderSummaryReturnsTheOrderWithLinesOrderedByProduct() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Bob");
        Address address = new Address();
        address.setCity("Berlin");
        address.setCountry("Germany");
        customer.setAddress(address);
        Order order = summaryOrder(customer, 5);
        order.setSubmittedTime(new Date(1_700_000_000_123L));
        summaryLine(order, 30, "Gamma", "5.00", 1, "5.00");
        summaryLine(order, 10, "Alpha", "10.00", 3, "30.00");
        summaryLine(order, 20, "Beta", "5.00", 2, "10.00");
        summaryOrder(customer, 6);
        when(services.loadCustomer()).thenReturn(customer);

        Response response = resource.getOrderSummary(5);

        assertEquals(200, response.getStatus());
        JSONObject summary = (JSONObject) response.getEntity();
        assertEquals(5, summary.get("orderId"));
        assertEquals("SUBMITTED", summary.get("status"));
        assertEquals(new BigDecimal("45.00"), summary.get("total"));
        assertEquals(formatted(1_700_000_000_123L), summary.get("submittedTime"));
        assertEquals(3, summary.get("lineCount"));
        assertEquals(6L, summary.get("itemCount"));
        JSONObject customerData = (JSONObject) summary.get("customer");
        assertEquals("Bob", customerData.get("name"));
        assertEquals("Berlin", customerData.get("city"));
        assertEquals("Germany", customerData.get("country"));
        JSONArray lines = (JSONArray) summary.get("lines");
        assertEquals(3, lines.size());
        int[] ids = {10, 20, 30};
        String[] names = {"Alpha", "Beta", "Gamma"};
        long[] quantities = {3, 2, 1};
        String[] prices = {"10.00", "5.00", "5.00"};
        String[] amounts = {"30.00", "10.00", "5.00"};
        for (int i = 0; i < 3; i++) {
            JSONObject line = (JSONObject) lines.get(i);
            assertEquals(ids[i], line.get("productId"));
            assertEquals(names[i], line.get("name"));
            assertEquals(quantities[i], line.get("quantity"));
            assertEquals(new BigDecimal(prices[i]), line.get("unitPrice"));
            assertEquals(new BigDecimal(amounts[i]), line.get("amount"));
        }
    }

    @Test
    public void getOrderSummaryOfAnUnsubmittedOrderOfACustomerWithoutAddress() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        customer.setName("Bob");
        Order order = summaryOrder(customer, 5);
        order.setStatus(Order.Status.OPEN);
        when(services.loadCustomer()).thenReturn(customer);

        JSONObject summary = (JSONObject) resource.getOrderSummary(5).getEntity();

        assertEquals("OPEN", summary.get("status"));
        assertNull(summary.get("submittedTime"));
        assertTrue(summary.containsKey("submittedTime"));
        assertEquals(0, summary.get("lineCount"));
        assertEquals(0L, summary.get("itemCount"));
        assertEquals(0, ((JSONArray) summary.get("lines")).size());
        JSONObject customerData = (JSONObject) summary.get("customer");
        assertEquals("Bob", customerData.get("name"));
        assertFalse(customerData.containsKey("city"));
        assertFalse(customerData.containsKey("country"));
    }

    @Test
    public void getOrderSummaryOfAnUnknownOrderOrOfAnotherCustomerIsNotFound() throws Exception {
        ResidentialCustomer customer = new ResidentialCustomer();
        summaryOrder(customer, 5);
        when(services.loadCustomer()).thenReturn(customer);
        for (int orderId : new int[] {99, 8}) {
            try {
                resource.getOrderSummary(orderId);
                fail();
            } catch (WebApplicationException e) {
                assertEquals(404, statusOf(e));
            }
        }
        when(services.loadCustomer()).thenReturn(new ResidentialCustomer());
        try {
            resource.getOrderSummary(5);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
    }

    @Test
    public void getOrderSummaryMapsErrorsToStatusCodesAndChangesNothing() throws Exception {
        doThrow(new CustomerDoesNotExistException()).when(services).loadCustomer();
        try {
            resource.getOrderSummary(5);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(404, statusOf(e));
        }
        doThrow(new GeneralPersistenceException()).when(services).loadCustomer();
        try {
            resource.getOrderSummary(5);
            fail();
        } catch (WebApplicationException e) {
            assertEquals(500, statusOf(e));
        }
        verify(services, never()).submit(anyLong());
        verify(services, never()).updateAddress(any(Address.class));
        verify(services, never()).updateInfo(any());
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
        assertEquals(Arrays.asList("name", "description", "businessPartner", "volumeDiscount"),
                fieldNames(data).subList(0, 4));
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
        assertEquals(Arrays.asList("name", "frequentCustomer", "householdSize"), fieldNames(data).subList(0, 3));
        JSONObject size = (JSONObject) ((JSONArray) data.get("formData")).get(2);
        assertEquals("number", size.get("type"));
        assertEquals("true", size.get("required"));
        assertEquals("{min:1,max:10,places:0}", size.get("constraints"));
    }

    @Test
    public void getCustomerFormMetaEndsWithTheAddressFieldsForBothCustomerTypes() throws Exception {
        List<String> address = Arrays.asList("addressLine1", "addressLine2", "city", "state", "country", "zip");
        List<String> labels = Arrays.asList("Address Line 1", "Address Line 2", "City", "State", "Country", "Zip");
        List<String> required = Arrays.asList("true", null, "true", null, "true", "true");
        for (Object customer : new Object[] {new BusinessCustomer(), new ResidentialCustomer()}) {
            when(services.loadCustomer()).thenReturn((org.pwte.example.domain.AbstractCustomer) customer);
            JSONObject data = (JSONObject) resource.getCustomerFormMeta().getEntity();
            JSONArray groups = (JSONArray) data.get("formData");
            int first = groups.size() - 6;
            assertEquals(address, fieldNames(data).subList(first, groups.size()));
            for (int i = 0; i < 6; i++) {
                JSONObject field = (JSONObject) groups.get(first + i);
                assertEquals(labels.get(i), field.get("label"));
                assertEquals("text", field.get("type"));
                assertEquals(required.get(i), field.get("required"));
                assertNull(field.get("readonly"));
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
}
