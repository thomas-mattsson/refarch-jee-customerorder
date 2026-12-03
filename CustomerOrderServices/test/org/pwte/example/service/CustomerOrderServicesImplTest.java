package org.pwte.example.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import javax.ejb.SessionContext;
import javax.persistence.EntityManager;
import javax.persistence.Query;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pwte.example.domain.AbstractCustomer;
import org.pwte.example.domain.Address;
import org.pwte.example.domain.BusinessCustomer;
import org.pwte.example.domain.LineItem;
import org.pwte.example.domain.Order;
import org.pwte.example.domain.Product;
import org.pwte.example.domain.ResidentialCustomer;
import org.pwte.example.exception.InvalidQuantityException;
import org.pwte.example.exception.NoLineItemsException;
import org.pwte.example.exception.OrderAlreadyOpenException;
import org.pwte.example.exception.OrderModifiedException;
import org.pwte.example.exception.OrderNotOpenException;
import org.pwte.example.exception.ProductDoesNotExistException;

/** Characterization tests of the order service. The EntityManager and the SessionContext are test doubles. */
public class CustomerOrderServicesImplTest {

    private CustomerOrderServicesImpl service;
    private EntityManager em;
    private Query query;
    private ResidentialCustomer customer;

    @Before
    public void setUp() {
        service = new CustomerOrderServicesImpl();
        em = mock(EntityManager.class);
        query = mock(Query.class);
        service.em = em;
        service.ctx = mock(SessionContext.class);
        Principal principal = mock(Principal.class);
        when(principal.getName()).thenReturn("bob");
        when(service.ctx.getCallerPrincipal()).thenReturn(principal);
        when(em.createQuery(anyString())).thenReturn(query);
        customer = new ResidentialCustomer();
        customer.setUser("bob");
        when(query.getSingleResult()).thenReturn(customer);
    }

    private Product product(int id, String price) {
        Product p = new Product();
        p.setProductId(id);
        p.setName("product " + id);
        p.setPrice(new BigDecimal(price));
        when(em.find(Product.class, id)).thenReturn(p);
        return p;
    }

    private LineItem request(int productId, long quantity, long version) {
        LineItem li = new LineItem();
        li.setProductId(productId);
        li.setQuantity(quantity);
        li.setVersion(version);
        return li;
    }

    private Order openOrder(long version) {
        Order order = new Order();
        order.setOrderId(7);
        order.setStatus(Order.Status.OPEN);
        order.setTotal(BigDecimal.ZERO);
        order.setVersion(version);
        order.setCustomer(customer);
        customer.setOpenOrder(order);
        return order;
    }

    private LineItem lineItemIn(Order order, int productId, long quantity, String amount) {
        LineItem li = new LineItem();
        li.setProductId(productId);
        li.setQuantity(quantity);
        li.setAmount(new BigDecimal(amount));
        li.setOrder(order);
        Set<LineItem> items = order.getLineitems() == null ? new HashSet<LineItem>() : order.getLineitems();
        items.add(li);
        order.setLineitems(items);
        return li;
    }

    // ---------------------------------------------------------------------------------- addLineItem

    @Test
    public void addLineItemRejectsZeroAndNegativeQuantity() throws Exception {
        product(1, "2.50");
        for (long quantity : new long[] {0, -3}) {
            try {
                service.addLineItem(request(1, quantity, 0));
                fail("quantity " + quantity + " must be rejected");
            } catch (InvalidQuantityException expected) {
                // expected
            }
        }
        verify(em, never()).persist(any());
    }

    @Test
    public void addLineItemRejectsUnknownProduct() throws Exception {
        when(em.find(Product.class, 99)).thenReturn(null);
        try {
            service.addLineItem(request(99, 1, 0));
            fail();
        } catch (ProductDoesNotExistException expected) {
            // expected
        }
        verify(em, never()).persist(any());
    }

    @Test
    public void addLineItemChecksTheQuantityBeforeTheProductIsChecked() throws Exception {
        when(em.find(Product.class, 99)).thenReturn(null);
        try {
            service.addLineItem(request(99, 0, 0));
            fail();
        } catch (InvalidQuantityException expected) {
            // expected: the quantity is checked first
        }
    }

    @Test
    public void addLineItemOpensAnOrderWhenThereIsNoneAndDoesNotCheckTheVersion() throws Exception {
        Product p = product(1, "2.50");
        Order result = service.addLineItem(request(1, 4, 99));

        assertEquals(Order.Status.OPEN, result.getStatus());
        assertSame(result, customer.getOpenOrder());
        assertEquals(1, result.getLineitems().size());
        LineItem created = result.getLineitems().iterator().next();
        assertEquals(1, created.getProductId());
        assertEquals(4, created.getQuantity());
        assertEquals(new BigDecimal("10.00"), created.getAmount());
        assertSame(p, created.getProduct());
        assertSame(result, created.getOrder());
        verify(em).persist(created);
        verify(em).persist(result);
    }

    @Test
    public void addLineItemAddsANewLineToAnExistingOrderWithTheSameVersion() throws Exception {
        product(1, "2.50");
        product(2, "10");
        Order order = openOrder(5);
        lineItemIn(order, 1, 2, "5.00");

        Order result = service.addLineItem(request(2, 3, 5));

        assertSame(order, result);
        assertEquals(2, result.getLineitems().size());
        ArgumentCaptor<LineItem> persisted = ArgumentCaptor.forClass(LineItem.class);
        verify(em).persist(persisted.capture());
        assertEquals(2, persisted.getValue().getProductId());
        assertEquals(7, persisted.getValue().getOrderId());
        assertEquals(new BigDecimal("30"), persisted.getValue().getAmount());
    }

    @Test
    public void addLineItemRejectsAStaleVersion() throws Exception {
        product(1, "2.50");
        openOrder(5);
        try {
            service.addLineItem(request(1, 1, 4));
            fail();
        } catch (OrderModifiedException expected) {
            // expected
        }
        verify(em, never()).persist(any());
    }

    @Test
    public void addLineItemForAProductAlreadyInTheOrderAddsQuantityAndAmount() throws Exception {
        product(1, "2.50");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 2, "5.00");

        Order result = service.addLineItem(request(1, 4, 5));

        assertSame(order, result);
        assertEquals(1, result.getLineitems().size());
        assertEquals(6, existing.getQuantity());
        assertEquals(new BigDecimal("15.00"), existing.getAmount());
        verify(em, never()).persist(any());
    }
    private void assertRejected(LineItem request) throws Exception {
        try {
            service.addLineItem(request);
            fail("request must be rejected");
        } catch (InvalidQuantityException expected) {
            // expected
        }
        verify(em, never()).persist(any());
    }

    @Test
    public void addLineItemAcceptsExactly100UnitsOfOneProduct() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");

        service.addLineItem(request(1, 40, 5));

        assertEquals(100, existing.getQuantity());
    }

    @Test
    public void addLineItemRejectsMoreThan100UnitsInNewLine() throws Exception {
        product(1, "1");
        assertRejected(request(1, 101, 0));
        assertNull(customer.getOpenOrder());
    }

    @Test
    public void addLineItemRejectsMoreThan100UnitsWhenOrderAlreadyHoldsTheProduct() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");

        assertRejected(request(1, 41, 5));

        assertEquals(60, existing.getQuantity());
        assertEquals(new BigDecimal("60"), existing.getAmount());
    }

    @Test
    public void addLineItemAcceptsExactly500UnitsInTheOrder() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        for (int id = 10; id < 14; id++) {
            lineItemIn(order, id, 100, "100");
        }

        Order result = service.addLineItem(request(1, 100, 5));

        assertEquals(5, result.getLineitems().size());
    }

    @Test
    public void addLineItemRejectsMoreThan500UnitsInTheOrder() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        for (int id = 10; id < 14; id++) {
            lineItemIn(order, id, 100, "100");
        }
        lineItemIn(order, 20, 50, "50");

        assertRejected(request(1, 51, 5));

        assertEquals(5, order.getLineitems().size());
    }

    @Test
    public void addLineItemChecksTheVersionBeforeTheMaximumQuantities() throws Exception {
        product(1, "1");
        openOrder(5);
        try {
            service.addLineItem(request(1, 101, 4));
            fail();
        } catch (OrderModifiedException expected) {
            // expected: the existing checks come first
        }
    }



    // -------------------------------------------------------------------------------------- openOrder

    @Test
    public void openOrderCreatesAnOpenOrderWithTotalZero() throws Exception {
        Order order = service.openOrder();
        assertEquals(Order.Status.OPEN, order.getStatus());
        assertEquals(0, order.getTotal().compareTo(BigDecimal.ZERO));
        assertSame(customer, order.getCustomer());
        assertSame(order, customer.getOpenOrder());
        verify(em).persist(order);
    }

    @Test(expected = OrderAlreadyOpenException.class)
    public void openOrderRejectsASecondOpenOrder() throws Exception {
        openOrder(0);
        service.openOrder();
    }

    // ---------------------------------------------------------------------------------------- submit

    @Test(expected = OrderNotOpenException.class)
    public void submitWithoutAnOpenOrderFails() throws Exception {
        service.submit(0);
    }

    @Test(expected = OrderNotOpenException.class)
    public void submitOfAnOrderThatIsNotOpenFails() throws Exception {
        Order order = openOrder(0);
        order.setStatus(Order.Status.SUBMITTED);
        service.submit(0);
    }

    @Test
    public void submitWithAStaleVersionFails() throws Exception {
        Order order = openOrder(3);
        lineItemIn(order, 1, 1, "1");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            assertEquals(Order.Status.OPEN, order.getStatus());
            assertSame(order, customer.getOpenOrder());
        }
    }

    @Test
    public void submitWithoutLineItemsFails() throws Exception {
        Order order = openOrder(3);
        for (Set<LineItem> items : new Set[] {null, new HashSet<LineItem>()}) {
            order.setLineitems(items);
            try {
                service.submit(3);
                fail();
            } catch (NoLineItemsException expected) {
                assertEquals(Order.Status.OPEN, order.getStatus());
            }
        }
    }

    @Test
    public void submitChecksTheVersionBeforeTheLineItems() throws Exception {
        openOrder(3);
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            // expected: no NoLineItemsException although the order is empty
        }
    }

    @Test
    public void submitMarksTheOrderSubmittedAndClosesTheOpenOrder() throws Exception {
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("10.00"));
        customer.setAddress(validAddress());
        lineItemIn(order, 1, 1, "1");
        Date before = new Date();

        service.submit(3);

        assertEquals(Order.Status.SUBMITTED, order.getStatus());
        assertNotNull(order.getSubmittedTime());
        assertTrue(!order.getSubmittedTime().before(before));
        assertNull(customer.getOpenOrder());
    }


    // ------------------------------------------------------------------------------ submit discounts

    private Order submitWith(AbstractCustomer c, String total) throws Exception {
        when(query.getSingleResult()).thenReturn(c);
        c.setAddress(validAddress());
        Order order = new Order();
        order.setStatus(Order.Status.OPEN);
        order.setVersion(1);
        order.setCustomer(c);
        order.setTotal(new BigDecimal(total));
        c.setOpenOrder(order);
        lineItemIn(order, 1, 1, "1");
        service.submit(1);
        return order;
    }

    private BusinessCustomer business(String volumeDiscount) {
        BusinessCustomer b = new BusinessCustomer();
        b.setUser("bob");
        b.setVolumeDiscount(volumeDiscount);
        return b;
    }

    private ResidentialCustomer residential(String frequent) {
        customer.setFrequentCustomer(frequent);
        return customer;
    }

    @Test
    public void businessVolumeDiscountCustomerGetsTenPercentFromOneHundred() throws Exception {
        assertEquals(new BigDecimal("90.00"), submitWith(business("Y"), "100.00").getTotal());
        assertEquals(new BigDecimal("224.55"), submitWith(business("Y"), "249.50").getTotal());
    }

    @Test
    public void businessDiscountIsRoundedHalfUp() throws Exception {
        assertEquals(new BigDecimal("90.05"), submitWith(business("Y"), "100.05").getTotal());
        assertEquals(new BigDecimal("100.04"), submitWith(business("Y"), "111.15").getTotal());
    }

    @Test
    public void businessCustomerBelowOneHundredOrWithoutFlagKeepsTheTotal() throws Exception {
        assertEquals(new BigDecimal("99.99"), submitWith(business("Y"), "99.99").getTotal());
        assertEquals(new BigDecimal("500.00"), submitWith(business("N"), "500.00").getTotal());
    }

    @Test
    public void frequentResidentialCustomerGetsFivePercentFromFifty() throws Exception {
        assertEquals(new BigDecimal("47.50"), submitWith(residential("Y"), "50.00").getTotal());
    }

    @Test
    public void residentialDiscountIsRoundedHalfUp() throws Exception {
        assertEquals(new BigDecimal("57.00"), submitWith(residential("Y"), "60.00").getTotal());
        assertEquals(new BigDecimal("47.60"), submitWith(residential("Y"), "50.10").getTotal());
        assertEquals(new BigDecimal("52.38"), submitWith(residential("Y"), "55.14").getTotal());
    }

    @Test
    public void residentialCustomerBelowFiftyOrNotFrequentKeepsTheTotal() throws Exception {
        assertEquals(new BigDecimal("49.99"), submitWith(residential("Y"), "49.99").getTotal());
        assertEquals(new BigDecimal("500.00"), submitWith(residential("N"), "500.00").getTotal());
    }

    @Test
    public void noDiscountWhenTheSubmitFails() throws Exception {
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("200.00"));
        customer.setFrequentCustomer("Y");
        lineItemIn(order, 1, 1, "1");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            assertEquals(new BigDecimal("200.00"), order.getTotal());
        }
    }



    // ------------------------------------------------------------------------------ submit new rules

    private Order submittable(String total) {
        Order order = openOrder(3);
        order.setTotal(total == null ? null : new BigDecimal(total));
        lineItemIn(order, 1, 1, "1");
        return order;
    }

    private void assertSubmitRejected(String messagePart) throws Exception {
        try {
            service.submit(3);
            fail("submit must be rejected");
        } catch (InvalidQuantityException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(messagePart));
        }
    }

    private void assertStillOpen(Order order) {
        assertEquals(Order.Status.OPEN, order.getStatus());
        assertNull(order.getSubmittedTime());
        assertSame(order, customer.getOpenOrder());
    }

    @Test
    public void submitRejectsATotalBelowTenAndKeepsTheOrderOpen() throws Exception {
        customer.setAddress(validAddress());
        Order order = submittable("9.99");
        assertSubmitRejected("minimum");
        assertStillOpen(order);
        assertEquals(new BigDecimal("9.99"), order.getTotal());
    }

    @Test
    public void submitRejectsAMissingTotal() throws Exception {
        customer.setAddress(validAddress());
        Order order = submittable(null);
        assertSubmitRejected("minimum");
        assertStillOpen(order);
    }

    @Test
    public void submitAcceptsATotalOfExactlyTen() throws Exception {
        customer.setAddress(validAddress());
        Order order = submittable("10.00");
        service.submit(3);
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
        assertNull(customer.getOpenOrder());
    }

    @Test
    public void submitRejectsACustomerWithoutAnAddressAndKeepsTheOrderOpen() throws Exception {
        Order order = submittable("500.00");
        assertSubmitRejected("address");
        assertStillOpen(order);
        assertEquals(new BigDecimal("500.00"), order.getTotal());
    }

    @Test
    public void submitReportsTheMinimumValueWhenBothRulesApply() throws Exception {
        Order order = submittable("9.99");
        assertSubmitRejected("minimum");
        assertStillOpen(order);
    }

    @Test
    public void submitChecksTheNewRulesAfterTheExistingChecks() throws Exception {
        Order order = submittable("1.00");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            assertStillOpen(order);
        }
        order.setLineitems(new HashSet<LineItem>());
        try {
            service.submit(3);
            fail();
        } catch (NoLineItemsException expected) {
            assertStillOpen(order);
        }
    }

    @Test
    public void submitChecksTheOpenOrderBeforeTheNewRules() throws Exception {
        try {
            service.submit(3);
            fail();
        } catch (OrderNotOpenException expected) {
            // expected: no customer address and no order total are looked at
        }
    }

    @Test
    public void submitAppliesTheDiscountToATotalThatPassedTheRules() throws Exception {
        assertEquals(new BigDecimal("90.00"), submitWith(business("Y"), "100.00").getTotal());
    }

    @Test
    public void submitDoesNotDiscountAnOrderThatIsRejected() throws Exception {
        customer.setFrequentCustomer("Y");
        Order order = submittable("200.00");
        assertSubmitRejected("address");
        assertEquals(new BigDecimal("200.00"), order.getTotal());
    }

    // ------------------------------------------------------------------------------- removeLineItem

    @Test
    public void removeLineItemWithASmallerQuantityReducesQuantityAndAmountAndKeepsTheLine() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem line = lineItemIn(order, 1, 5, "12.50");

        Order result = service.removeLineItem(1, 2, 2);

        assertSame(order, result);
        assertEquals(1, result.getLineitems().size());
        assertEquals(3, line.getQuantity());
        assertEquals(new BigDecimal("7.50"), line.getAmount());
        verify(em, never()).remove(any());
    }

    @Test
    public void removeLineItemWithTheFullOrALargerQuantityRemovesTheLine() throws Exception {
        product(1, "2.50");
        for (long quantity : new long[] {5, 6, 1000}) {
            Order order = openOrder(2);
            LineItem line = lineItemIn(order, 1, 5, "12.50");
            Order result = service.removeLineItem(1, 2, quantity);
            assertTrue(result.getLineitems().isEmpty());
            verify(em).remove(line);
        }
    }

    @Test
    public void removeLineItemWithAQuantityOfZeroOrLessIsRejectedAndChangesNothing() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem line = lineItemIn(order, 1, 5, "12.50");
        for (long quantity : new long[] {0, -1}) {
            try {
                service.removeLineItem(1, 2, quantity);
                fail();
            } catch (InvalidQuantityException expected) {
                assertEquals(5, line.getQuantity());
                assertEquals(new BigDecimal("12.50"), line.getAmount());
            }
        }
        verify(em, never()).remove(any());
    }

    @Test
    public void removeLineItemWithAQuantityKeepsTheExistingChecks() throws Exception {
        product(1, "1");
        product(2, "1");
        Order order = openOrder(2);
        lineItemIn(order, 2, 3, "3");
        try {
            service.removeLineItem(1, 2, 1);
            fail();
        } catch (NoLineItemsException expected) {
            // product 1 is not in the order
        }
        try {
            service.removeLineItem(2, 1, 1);
            fail();
        } catch (OrderModifiedException expected) {
            // stale version
        }
        when(em.find(Product.class, 9)).thenReturn(null);
        try {
            service.removeLineItem(9, 2, 1);
            fail();
        } catch (ProductDoesNotExistException expected) {
            // unknown product
        }
        customer.setOpenOrder(null);
        try {
            service.removeLineItem(2, 2, 1);
            fail();
        } catch (OrderNotOpenException expected) {
            // no open order
        }
    }

    // ------------------------------------------------------------------------ removeLineItem (all)

    @Test(expected = ProductDoesNotExistException.class)
    public void removeLineItemOfAnUnknownProductFails() throws Exception {
        when(em.find(Product.class, 9)).thenReturn(null);
        service.removeLineItem(9, 0);
    }

    @Test(expected = OrderNotOpenException.class)
    public void removeLineItemWithoutAnOpenOrderFails() throws Exception {
        product(1, "1");
        service.removeLineItem(1, 0);
    }

    @Test(expected = OrderNotOpenException.class)
    public void removeLineItemFromAnOrderThatIsNotOpenFails() throws Exception {
        product(1, "1");
        openOrder(0).setStatus(Order.Status.SUBMITTED);
        service.removeLineItem(1, 0);
    }

    @Test(expected = OrderModifiedException.class)
    public void removeLineItemWithAStaleVersionFails() throws Exception {
        product(1, "1");
        Order order = openOrder(2);
        lineItemIn(order, 1, 1, "1");
        service.removeLineItem(1, 1);
    }

    @Test
    public void removeLineItemOfAProductThatIsNotInTheOrderFails() throws Exception {
        product(1, "1");
        product(2, "1");
        Order order = openOrder(2);
        lineItemIn(order, 2, 1, "1");
        try {
            service.removeLineItem(1, 2);
            fail();
        } catch (NoLineItemsException expected) {
            assertEquals(1, order.getLineitems().size());
            verify(em, never()).remove(any());
        }
    }

    @Test
    public void removeLineItemRemovesTheLineAndKeepsTheOthers() throws Exception {
        product(1, "1");
        product(2, "1");
        Order order = openOrder(2);
        LineItem first = lineItemIn(order, 1, 1, "1");
        LineItem second = lineItemIn(order, 2, 1, "1");

        Order result = service.removeLineItem(1, 2);

        assertSame(order, result);
        assertEquals(1, result.getLineitems().size());
        assertTrue(result.getLineitems().contains(second));
        verify(em).remove(first);
    }

    // ------------------------------------------------------------------ customer, history, updates

    @Test
    public void loadCustomerQueriesWithTheNameOfTheCaller() throws Exception {
        assertSame(customer, service.loadCustomer());
        verify(query).setParameter("user", "bob");
    }

    @Test
    public void loadCustomerHistoryReturnsTheOrdersOfTheCustomer() throws Exception {
        Set<Order> orders = new HashSet<Order>();
        orders.add(new Order());
        customer.setOrders(orders);
        assertSame(orders, service.loadCustomerHistory());
    }

    @Test
    public void getOrderHistoryLastUpdatedTimeReturnsTheQueryResultForTheCaller() {
        Date last = new Date(1000L);
        when(query.getSingleResult()).thenReturn(last);
        assertSame(last, service.getOrderHistoryLastUpdatedTime());
        verify(query).setParameter("user", "bob");
    }

    private Address validAddress() {
        Address address = new Address();
        address.setAddressLine1("1 Main Street");
        address.setCity("Springfield");
        address.setCountry("US");
        address.setZip("12345");
        return address;
    }

    private void assertAddressRejected(Address address, String field) throws Exception {
        Address old = new Address();
        customer.setAddress(old);
        try {
            service.updateAddress(address);
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(field));
        }
        assertSame(old, customer.getAddress());
    }

    @Test
    public void updateAddressReplacesTheAddressOfTheCustomer() throws Exception {
        Address address = validAddress();
        service.updateAddress(address);
        assertSame(address, customer.getAddress());
    }

    @Test
    public void updateAddressAcceptsMissingOptionalFields() throws Exception {
        Address address = validAddress();
        address.setAddressLine2(null);
        address.setState(null);
        service.updateAddress(address);
        assertSame(address, customer.getAddress());
    }

    @Test
    public void updateAddressRejectsAMissingAddressLine1() throws Exception {
        Address address = validAddress();
        address.setAddressLine1(null);
        assertAddressRejected(address, "addressLine1");
    }

    @Test
    public void updateAddressRejectsABlankCity() throws Exception {
        Address address = validAddress();
        address.setCity("   ");
        assertAddressRejected(address, "city");
    }

    @Test
    public void updateAddressRejectsAnEmptyCountry() throws Exception {
        Address address = validAddress();
        address.setCountry("");
        assertAddressRejected(address, "country");
    }

    @Test
    public void updateAddressRejectsAMissingZip() throws Exception {
        Address address = validAddress();
        address.setZip(null);
        assertAddressRejected(address, "zip");
    }

    private HashMap<String, Object> info(String type, String key, Object value) {
        HashMap<String, Object> info = new HashMap<String, Object>();
        info.put("type", type);
        if (key != null) info.put(key, value);
        return info;
    }

    private void assertInfoRejected(HashMap<String, Object> info, String message) throws Exception {
        try {
            service.updateInfo(info);
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(message));
        }
    }

    @Test
    public void updateInfoRejectsAnUnknownOrMissingType() throws Exception {
        assertInfoRejected(info("OTHER", null, null), "type");
        assertInfoRejected(info(null, null, null), "type");
    }

    @Test
    public void updateInfoRejectsATypeThatDoesNotMatchTheCustomer() throws Exception {
        assertInfoRejected(info("BUSINESS", "description", "wholesale"), "match");
        when(query.getSingleResult()).thenReturn(new BusinessCustomer());
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 3), "match");
    }

    @Test
    public void updateInfoRejectsAMissingOrTooLongBusinessDescription() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        business.setDescription("old");
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("BUSINESS", null, null), "description");
        assertInfoRejected(info("BUSINESS", "description", new String(new char[201]).replace('\0', 'x')), "200");
        assertEquals("old", business.getDescription());
    }

    @Test
    public void updateInfoAcceptsABusinessDescriptionOf200Characters() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        when(query.getSingleResult()).thenReturn(business);
        String description = new String(new char[200]).replace('\0', 'x');
        service.updateInfo(info("BUSINESS", "description", description));
        assertEquals(description, business.getDescription());
    }

    @Test
    public void updateInfoRejectsAMissingOrOutOfRangeHouseholdSize() throws Exception {
        customer.setHouseholdSize((short) 2);
        assertInfoRejected(info("RESIDENTIAL", null, null), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 0), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 11), "householdSize");
        assertEquals(2, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoAcceptsTheHouseholdSizeLimits() throws Exception {
        service.updateInfo(info("RESIDENTIAL", "householdSize", 1));
        assertEquals(1, customer.getHouseholdSize());
        service.updateInfo(info("RESIDENTIAL", "householdSize", 10));
        assertEquals(10, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoOfABusinessCustomerSetsTheDescription() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        when(query.getSingleResult()).thenReturn(business);
        HashMap<String, Object> info = new HashMap<String, Object>();
        info.put("type", "BUSINESS");
        info.put("description", "wholesale");
        service.updateInfo(info);
        assertEquals("wholesale", business.getDescription());
    }

    @Test
    public void updateInfoOfAResidentialCustomerSetsTheHouseholdSize() throws Exception {
        HashMap<String, Object> info = new HashMap<String, Object>();
        info.put("type", "RESIDENTIAL");
        info.put("householdSize", Integer.valueOf(4));
        service.updateInfo(info);
        assertEquals(4, customer.getHouseholdSize());
    }
}
