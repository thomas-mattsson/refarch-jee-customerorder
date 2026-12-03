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
import org.pwte.example.exception.OrderNotSubmittableException;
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

    // ------------------------------------------------------------------ addLineItem quantity limits

    @Test
    public void addLineItemAcceptsExactly100UnitsInANewLine() throws Exception {
        product(1, "1");
        Order result = service.addLineItem(request(1, 100, 0));
        assertEquals(100, result.getLineitems().iterator().next().getQuantity());
    }

    @Test
    public void addLineItemRejectsMoreThan100UnitsAndOpensNoOrder() throws Exception {
        product(1, "1");
        try {
            service.addLineItem(request(1, 101, 0));
            fail();
        } catch (InvalidQuantityException expected) {
            assertNull(customer.getOpenOrder());
            verify(em, never()).persist(any());
        }
    }

    @Test
    public void addLineItemAcceptsAMergeThatReaches100Units() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");

        service.addLineItem(request(1, 40, 5));

        assertEquals(100, existing.getQuantity());
    }

    @Test
    public void addLineItemRejectsAMergeAbove100UnitsAndChangesNothing() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");
        try {
            service.addLineItem(request(1, 41, 5));
            fail();
        } catch (InvalidQuantityException expected) {
            assertEquals(60, existing.getQuantity());
            assertEquals(new BigDecimal("60"), existing.getAmount());
            assertEquals(1, order.getLineitems().size());
            verify(em, never()).persist(any());
        }
    }

    @Test
    public void addLineItemAcceptsAnOrderTotalOf500Units() throws Exception {
        product(5, "1");
        Order order = openOrder(5);
        for (int id = 1; id <= 4; id++) {
            lineItemIn(order, id, 100, "100");
        }

        Order result = service.addLineItem(request(5, 100, 5));

        assertEquals(5, result.getLineitems().size());
    }

    @Test
    public void addLineItemRejectsAnOrderTotalAbove500UnitsForANewLine() throws Exception {
        product(5, "1");
        Order order = openOrder(5);
        for (int id = 1; id <= 4; id++) {
            lineItemIn(order, id, 100, "100");
        }
        LineItem small = lineItemIn(order, 6, 50, "50");
        try {
            service.addLineItem(request(5, 51, 5));
            fail();
        } catch (InvalidQuantityException expected) {
            assertEquals(5, order.getLineitems().size());
            assertEquals(50, small.getQuantity());
            verify(em, never()).persist(any());
        }
    }

    @Test
    public void addLineItemRejectsAnOrderTotalAbove500UnitsForAMerge() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem first = lineItemIn(order, 1, 50, "50");
        for (int id = 2; id <= 5; id++) {
            lineItemIn(order, id, 100, "100");
        }
        lineItemIn(order, 6, 50, "50");
        try {
            service.addLineItem(request(1, 1, 5));
            fail();
        } catch (InvalidQuantityException expected) {
            assertEquals(50, first.getQuantity());
        }
    }

    @Test
    public void addLineItemChecksTheVersionBeforeTheQuantityLimits() throws Exception {
        product(1, "1");
        openOrder(5);
        try {
            service.addLineItem(request(1, 101, 4));
            fail();
        } catch (OrderModifiedException expected) {
            // expected: the version check comes first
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

    private Order submitOrderOf(AbstractCustomer who, String total) throws Exception {
        when(query.getSingleResult()).thenReturn(who);
        who.setAddress(validAddress());
        Order order = new Order();
        order.setStatus(Order.Status.OPEN);
        order.setTotal(new BigDecimal(total));
        order.setVersion(3);
        order.setCustomer(who);
        who.setOpenOrder(order);
        lineItemIn(order, 1, 1, total);
        service.submit(3);
        return order;
    }

    private BusinessCustomer business(String volumeDiscount) {
        BusinessCustomer business = new BusinessCustomer();
        business.setUser("bob");
        business.setVolumeDiscount(volumeDiscount);
        return business;
    }

    private ResidentialCustomer residential(String frequent) {
        customer.setFrequentCustomer(frequent);
        return customer;
    }

    @Test
    public void submitGivesAVolumeDiscountCustomerTenPercentFrom100() throws Exception {
        Order order = submitOrderOf(business("Y"), "100.00");
        assertEquals(new BigDecimal("90.00"), order.getTotal());
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
    }

    @Test
    public void submitGivesAVolumeDiscountCustomerNoDiscountBelow100() throws Exception {
        Order order = submitOrderOf(business("Y"), "99.99");
        assertEquals(new BigDecimal("99.99"), order.getTotal());
    }

    @Test
    public void submitGivesABusinessCustomerWithoutTheFlagNoDiscount() throws Exception {
        Order order = submitOrderOf(business("N"), "500.00");
        assertEquals(new BigDecimal("500.00"), order.getTotal());
    }

    @Test
    public void submitGivesAFrequentResidentialCustomerFivePercentFrom50() throws Exception {
        Order order = submitOrderOf(residential("Y"), "50.00");
        assertEquals(new BigDecimal("47.50"), order.getTotal());
    }

    @Test
    public void submitGivesAFrequentResidentialCustomerNoDiscountBelow50() throws Exception {
        Order order = submitOrderOf(residential("Y"), "49.99");
        assertEquals(new BigDecimal("49.99"), order.getTotal());
    }

    @Test
    public void submitGivesANonFrequentResidentialCustomerNoDiscount() throws Exception {
        Order order = submitOrderOf(residential("N"), "500.00");
        assertEquals(new BigDecimal("500.00"), order.getTotal());
    }

    @Test
    public void submitRoundsTheDiscountedTotalHalfUp() throws Exception {
        // 50.10 * 0.95 = 47.595 -> 47.60 ; 100.05 * 0.90 = 90.045 -> 90.05
        assertEquals(new BigDecimal("47.60"), submitOrderOf(residential("Y"), "50.10").getTotal());
        assertEquals(new BigDecimal("90.05"), submitOrderOf(business("Y"), "100.05").getTotal());
    }

    @Test
    public void submitDoesNotDiscountWhenASubmitCheckFails() throws Exception {
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("200.00"));
        customer.setFrequentCustomer("Y");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            assertEquals(new BigDecimal("200.00"), order.getTotal());
        }
    }



    // ------------------------------------------------------------------------- submit minimum and address

    private Order orderWithTotal(String total) {
        Order order = openOrder(3);
        order.setTotal(total == null ? null : new BigDecimal(total));
        lineItemIn(order, 1, 1, "1");
        return order;
    }

    private void assertSubmitRejected(Order order, String messagePart) throws Exception {
        try {
            service.submit(3);
            fail("expected OrderNotSubmittableException");
        } catch (OrderNotSubmittableException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(messagePart));
            assertEquals(Order.Status.OPEN, order.getStatus());
            assertSame(order, customer.getOpenOrder());
            assertNull(order.getSubmittedTime());
        }
    }

    @Test
    public void submitRejectsATotalBelow10AndKeepsTheOrderOpen() throws Exception {
        customer.setAddress(validAddress());
        Order order = orderWithTotal("9.99");
        assertSubmitRejected(order, "10.00");
        assertEquals(new BigDecimal("9.99"), order.getTotal());
    }

    @Test
    public void submitRejectsAMissingTotal() throws Exception {
        customer.setAddress(validAddress());
        assertSubmitRejected(orderWithTotal(null), "10.00");
    }

    @Test
    public void submitAcceptsATotalOfExactly10() throws Exception {
        customer.setAddress(validAddress());
        Order order = orderWithTotal("10.00");
        service.submit(3);
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
        assertEquals(new BigDecimal("10.00"), order.getTotal());
    }

    @Test
    public void submitRejectsACustomerWithoutAnAddressAndKeepsTheOrderOpen() throws Exception {
        assertSubmitRejected(orderWithTotal("10.00"), "address");
    }

    @Test
    public void submitReportsTheMinimumValueWhenBothRulesApply() throws Exception {
        Order order = orderWithTotal("5.00");
        try {
            service.submit(3);
            fail();
        } catch (OrderNotSubmittableException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("10.00"));
            assertTrue(expected.getMessage(), !expected.getMessage().contains("address"));
            assertEquals(Order.Status.OPEN, order.getStatus());
        }
    }

    @Test
    public void submitChecksTheExistingRulesBeforeTheNewOnes() throws Exception {
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("1.00"));
        try {
            service.submit(3);
            fail();
        } catch (NoLineItemsException expected) {
            // expected: no line items is reported before the minimum value
        }
        lineItemIn(order, 1, 1, "1");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            // expected: the version is checked before the minimum value
        }
    }

    @Test
    public void submitDoesNotDiscountAnOrderThatIsRejected() throws Exception {
        customer.setFrequentCustomer("Y");
        Order order = orderWithTotal("9.99");
        try {
            service.submit(3);
            fail();
        } catch (OrderNotSubmittableException expected) {
            assertEquals(new BigDecimal("9.99"), order.getTotal());
        }
    }

    @Test
    public void submitDiscountsTheTotalOfAnOrderThatPassedBothRules() throws Exception {
        customer.setFrequentCustomer("Y");
        customer.setAddress(validAddress());
        Order order = orderWithTotal("50.00");
        service.submit(3);
        assertEquals(new BigDecimal("47.50"), order.getTotal());
    }

    // ------------------------------------------------------------------------------- removeLineItem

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

    // ------------------------------------------------------------------ removeLineItem with quantity

    @Test
    public void removeLineItemWithASmallerQuantityReducesQuantityAndAmountAndKeepsTheLine() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");

        Order result = service.removeLineItem(1, 2, 2);

        assertSame(order, result);
        assertEquals(1, result.getLineitems().size());
        assertEquals(3, item.getQuantity());
        assertEquals(new BigDecimal("7.50"), item.getAmount());
        verify(em, never()).remove(any());
    }

    @Test
    public void removeLineItemWithAQuantityOfOneLessThanTheLineKeepsOneUnit() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");
        service.removeLineItem(1, 2, 4);
        assertEquals(1, item.getQuantity());
        assertEquals(new BigDecimal("2.50"), item.getAmount());
    }

    @Test
    public void removeLineItemWithTheFullQuantityRemovesTheLine() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");

        Order result = service.removeLineItem(1, 2, 5);

        assertTrue(result.getLineitems().isEmpty());
        verify(em).remove(item);
    }

    @Test
    public void removeLineItemWithALargerQuantityRemovesTheLine() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");

        Order result = service.removeLineItem(1, 2, 50);

        assertTrue(result.getLineitems().isEmpty());
        verify(em).remove(item);
    }

    @Test
    public void removeLineItemWithZeroOrNegativeQuantityIsRejectedAndChangesNothing() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");
        for (long quantity : new long[] {0, -1}) {
            try {
                service.removeLineItem(1, 2, quantity);
                fail("quantity " + quantity + " must be rejected");
            } catch (InvalidQuantityException expected) {
                assertEquals(5, item.getQuantity());
                assertEquals(new BigDecimal("12.50"), item.getAmount());
                verify(em, never()).remove(any());
            }
        }
    }

    @Test(expected = OrderModifiedException.class)
    public void removeLineItemWithAQuantityAndAStaleVersionFails() throws Exception {
        product(1, "1");
        Order order = openOrder(2);
        lineItemIn(order, 1, 5, "5");
        service.removeLineItem(1, 1, 1);
    }

    @Test
    public void removeLineItemWithAQuantityOfAProductThatIsNotInTheOrderFails() throws Exception {
        product(1, "1");
        product(2, "1");
        Order order = openOrder(2);
        lineItemIn(order, 2, 5, "5");
        try {
            service.removeLineItem(1, 2, 1);
            fail();
        } catch (NoLineItemsException expected) {
            assertEquals(1, order.getLineitems().size());
        }
    }

    // ------------------------------------------------------------------ customer, history, updates

    @Test
    public void loadCustomerQueriesWithTheNameOfTheCaller() throws Exception {
        assertSame(customer, service.loadCustomer());
        verify(query).setParameter("user", "bob");
    }

    @Test
    public void loadCustomerOfAnUnknownUserThrowsCustomerDoesNotExist() throws Exception {
        when(query.getSingleResult()).thenThrow(new javax.persistence.NoResultException());
        try {
            service.loadCustomer();
            fail();
        } catch (org.pwte.example.exception.CustomerDoesNotExistException expected) {
            // expected
        }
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
            fail("expected rejection for " + field);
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
    public void updateAddressRejectsAMissingOrBlankRequiredField() throws Exception {
        for (String value : new String[] {null, "", "   "}) {
            Address a = validAddress();
            a.setAddressLine1(value);
            assertAddressRejected(a, "addressLine1");
            a = validAddress();
            a.setCity(value);
            assertAddressRejected(a, "city");
            a = validAddress();
            a.setCountry(value);
            assertAddressRejected(a, "country");
            a = validAddress();
            a.setZip(value);
            assertAddressRejected(a, "zip");
        }
    }

    // ------------------------------------------------------------------------------------ updateInfo

    private HashMap<String, Object> info(String type, String key, Object value) {
        HashMap<String, Object> info = new HashMap<String, Object>();
        if (type != null) info.put("type", type);
        if (key != null) info.put(key, value);
        return info;
    }

    private void assertInfoRejected(HashMap<String, Object> info, String messagePart) throws Exception {
        try {
            service.updateInfo(info);
            fail("expected rejection: " + info);
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(messagePart));
        }
    }

    @Test
    public void updateInfoRejectsAnUnknownOrMissingType() throws Exception {
        customer.setHouseholdSize((short) 3);
        assertInfoRejected(info("OTHER", "householdSize", 4), "type");
        assertInfoRejected(info("business", "householdSize", 4), "type");
        assertInfoRejected(info(null, "householdSize", 4), "type");
        assertEquals(3, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoRejectsATypeThatDoesNotMatchTheCustomer() throws Exception {
        customer.setHouseholdSize((short) 3);
        assertInfoRejected(info("BUSINESS", "description", "wholesale"), "BUSINESS");

        BusinessCustomer business = new BusinessCustomer();
        business.setDescription("old");
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 4), "RESIDENTIAL");
        assertEquals("old", business.getDescription());
        assertEquals(3, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoRejectsAMissingOrTooLongBusinessDescription() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        business.setDescription("old");
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("BUSINESS", null, null), "description");
        assertInfoRejected(info("BUSINESS", "description", null), "description");
        assertInfoRejected(info("BUSINESS", "description", new String(new char[201]).replace('\0', 'x')), "description");
        assertEquals("old", business.getDescription());
    }

    @Test
    public void updateInfoAcceptsABusinessDescriptionOfExactly200Characters() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        when(query.getSingleResult()).thenReturn(business);
        String description = new String(new char[200]).replace('\0', 'x');
        service.updateInfo(info("BUSINESS", "description", description));
        assertEquals(description, business.getDescription());
    }

    @Test
    public void updateInfoRejectsAMissingOrOutOfRangeHouseholdSize() throws Exception {
        customer.setHouseholdSize((short) 3);
        assertInfoRejected(info("RESIDENTIAL", null, null), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", null), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 0), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 11), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", "4"), "householdSize");
        assertEquals(3, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoAcceptsTheBoundsOfTheHouseholdSize() throws Exception {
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
