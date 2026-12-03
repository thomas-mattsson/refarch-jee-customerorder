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
import org.pwte.example.exception.InvalidOrderException;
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

    // ------------------------------------------------------------------------ maximum quantities

    private void assertRejectedAndUnchanged(LineItem request, Order order, int lines, long... quantities)
            throws Exception {
        try {
            service.addLineItem(request);
            fail("must be rejected");
        } catch (InvalidQuantityException expected) {
            // expected
        }
        verify(em, never()).persist(any());
        if (order != null) {
            assertEquals(lines, order.getLineitems().size());
            long sum = 0;
            for (LineItem li : order.getLineitems()) {
                sum += li.getQuantity();
            }
            long expectedSum = 0;
            for (long q : quantities) {
                expectedSum += q;
            }
            assertEquals(expectedSum, sum);
        }
    }

    @Test
    public void addLineItemAcceptsExactly100UnitsInANewOrder() throws Exception {
        product(1, "1");
        Order result = service.addLineItem(request(1, 100, 0));
        assertEquals(100, result.getLineitems().iterator().next().getQuantity());
    }

    @Test
    public void addLineItemRejects101UnitsAndOpensNoOrder() throws Exception {
        product(1, "1");
        try {
            service.addLineItem(request(1, 101, 0));
            fail();
        } catch (InvalidQuantityException expected) {
            // expected
        }
        assertNull(customer.getOpenOrder());
        verify(em, never()).persist(any());
    }

    @Test
    public void addLineItemAcceptsAQuantityThatBringsTheLineToExactly100() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");
        service.addLineItem(request(1, 40, 5));
        assertEquals(100, existing.getQuantity());
    }

    @Test
    public void addLineItemRejectsAQuantityThatBringsTheLineAbove100() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");
        assertRejectedAndUnchanged(request(1, 41, 5), order, 1, 60);
        assertEquals(new BigDecimal("60"), existing.getAmount());
    }

    @Test
    public void addLineItemRejectsALineAbove100EvenWhenTheOrderIsEmptyOtherwise() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        lineItemIn(order, 1, 100, "100");
        assertRejectedAndUnchanged(request(1, 1, 5), order, 1, 100);
    }

    @Test
    public void addLineItemRejectsAHugeQuantityWithoutOverflow() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        lineItemIn(order, 1, 1, "1");
        assertRejectedAndUnchanged(request(1, Long.MAX_VALUE, 5), order, 1, 1);
    }

    @Test
    public void addLineItemAcceptsAnOrderOfExactly500Units() throws Exception {
        for (int id = 1; id <= 5; id++) {
            product(id, "1");
        }
        Order order = openOrder(5);
        for (int id = 1; id <= 4; id++) {
            lineItemIn(order, id, 100, "100");
        }
        Order result = service.addLineItem(request(5, 100, 5));
        assertEquals(5, result.getLineitems().size());
    }

    @Test
    public void addLineItemRejectsARequestThatBringsTheOrderAbove500() throws Exception {
        for (int id = 1; id <= 6; id++) {
            product(id, "1");
        }
        Order order = openOrder(5);
        for (int id = 1; id <= 5; id++) {
            lineItemIn(order, id, 100, "100");
        }
        assertRejectedAndUnchanged(request(6, 1, 5), order, 5, 500);
    }

    @Test
    public void addLineItemRejectsAnOrderAbove500WhenAddingToAnExistingLine() throws Exception {
        for (int id = 1; id <= 6; id++) {
            product(id, "1");
        }
        Order order = openOrder(5);
        for (int id = 1; id <= 4; id++) {
            lineItemIn(order, id, 100, "100");
        }
        lineItemIn(order, 5, 40, "40");
        lineItemIn(order, 6, 40, "40");
        // the line of product 5 would hold 61 (fine), but the order would hold 501
        assertRejectedAndUnchanged(request(5, 21, 5), order, 6, 480);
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

    @Test
    public void addLineItemChecksTheProductBeforeTheMaximumQuantities() throws Exception {
        when(em.find(Product.class, 99)).thenReturn(null);
        try {
            service.addLineItem(request(99, 101, 0));
            fail();
        } catch (ProductDoesNotExistException expected) {
            // expected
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
        customer.setAddress(validAddress());
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("10.00"));
        lineItemIn(order, 1, 1, "10.00");
        Date before = new Date();

        service.submit(3);

        assertEquals(Order.Status.SUBMITTED, order.getStatus());
        assertNotNull(order.getSubmittedTime());
        assertTrue(!order.getSubmittedTime().before(before));
        assertNull(customer.getOpenOrder());
    }

    // ------------------------------------------------------------------------- submit validation rules

    @Test
    public void submitRejectsAnOrderWithTotalLessThan10() throws Exception {
        customer.setAddress(validAddress());
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("9.99"));
        lineItemIn(order, 1, 1, "9.99");
        try {
            service.submit(3);
            fail();
        } catch (InvalidOrderException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("10.00"));
            assertEquals(Order.Status.OPEN, order.getStatus());
            assertSame(order, customer.getOpenOrder());
        }
    }

    @Test
    public void submitAcceptsAnOrderWithTotalOfExactly10() throws Exception {
        customer.setAddress(validAddress());
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("10.00"));
        lineItemIn(order, 1, 1, "10.00");
        service.submit(3);
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
        assertNull(customer.getOpenOrder());
    }

    @Test
    public void submitRejectsAnOrderWhenCustomerHasNoAddress() throws Exception {
        customer.setAddress(null);
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("15.00"));
        lineItemIn(order, 1, 1, "15.00");
        try {
            service.submit(3);
            fail();
        } catch (InvalidOrderException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("address"));
            assertEquals(Order.Status.OPEN, order.getStatus());
            assertSame(order, customer.getOpenOrder());
        }
    }

    @Test
    public void submitReportsMinimumValueWhenBothTotalIsLessThan10AndCustomerHasNoAddress() throws Exception {
        customer.setAddress(null);
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("5.00"));
        lineItemIn(order, 1, 1, "5.00");
        try {
            service.submit(3);
            fail();
        } catch (InvalidOrderException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("10.00"));
            assertEquals(Order.Status.OPEN, order.getStatus());
            assertSame(order, customer.getOpenOrder());
        }
    }

    @Test
    public void submitChecksExistingRulesBeforeMinimumTotalAndAddress() throws Exception {
        // stale version checked first
        customer.setAddress(null);
        Order order = openOrder(3);
        order.setTotal(new BigDecimal("5.00"));
        lineItemIn(order, 1, 1, "5.00");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            // expected: version checked before total/address
        }

        // no line items checked next
        order.setLineitems(new HashSet<LineItem>());
        try {
            service.submit(3);
            fail();
        } catch (NoLineItemsException expected) {
            // expected: line items checked before total/address
        }
    }

    // ------------------------------------------------------------------------------ submit discounts

    private BusinessCustomer businessCustomer(String volumeDiscount) {
        BusinessCustomer business = new BusinessCustomer();
        business.setUser("bob");
        business.setVolumeDiscount(volumeDiscount);
        when(query.getSingleResult()).thenReturn(business);
        return business;
    }

    private Order submittableOrder(AbstractCustomer owner, String total) {
        owner.setAddress(validAddress());
        Order order = new Order();
        order.setOrderId(7);
        order.setStatus(Order.Status.OPEN);
        order.setTotal(new BigDecimal(total));
        order.setVersion(3);
        order.setCustomer(owner);
        owner.setOpenOrder(order);
        lineItemIn(order, 1, 1, total);
        return order;
    }

    @Test
    public void submitGivesAVolumeDiscountCustomerTenPercentOffAtExactly100() throws Exception {
        Order order = submittableOrder(businessCustomer("Y"), "100.00");
        service.submit(3);
        assertEquals(new BigDecimal("90.00"), order.getTotal());
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
    }

    @Test
    public void submitGivesAVolumeDiscountCustomerTenPercentOffAbove100() throws Exception {
        Order order = submittableOrder(businessCustomer("Y"), "250.50");
        service.submit(3);
        assertEquals(new BigDecimal("225.45"), order.getTotal());
    }

    @Test
    public void submitRoundsTheVolumeDiscountedTotalHalfUp() throws Exception {
        Order order = submittableOrder(businessCustomer("Y"), "100.05");
        service.submit(3);
        // 100.05 * 0.9 = 90.045
        assertEquals(new BigDecimal("90.05"), order.getTotal());
    }

    @Test
    public void submitGivesNoVolumeDiscountBelow100() throws Exception {
        Order order = submittableOrder(businessCustomer("Y"), "99.99");
        service.submit(3);
        assertEquals(new BigDecimal("99.99"), order.getTotal());
    }

    @Test
    public void submitGivesNoVolumeDiscountWithoutTheFlag() throws Exception {
        for (String flag : new String[] {"N", null}) {
            Order order = submittableOrder(businessCustomer(flag), "500.00");
            service.submit(3);
            assertEquals(new BigDecimal("500.00"), order.getTotal());
        }
    }

    @Test
    public void submitGivesAFrequentResidentialCustomerFivePercentOffAtExactly50() throws Exception {
        customer.setFrequentCustomer("Y");
        Order order = submittableOrder(customer, "50.00");
        service.submit(3);
        assertEquals(new BigDecimal("47.50"), order.getTotal());
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
    }

    @Test
    public void submitRoundsTheFrequentCustomerTotalHalfUp() throws Exception {
        customer.setFrequentCustomer("Y");
        Order order = submittableOrder(customer, "50.10");
        service.submit(3);
        // 50.10 * 0.95 = 47.595
        assertEquals(new BigDecimal("47.60"), order.getTotal());
    }

    @Test
    public void submitGivesNoFrequentCustomerDiscountBelow50() throws Exception {
        customer.setFrequentCustomer("Y");
        Order order = submittableOrder(customer, "49.99");
        service.submit(3);
        assertEquals(new BigDecimal("49.99"), order.getTotal());
    }

    @Test
    public void submitGivesNoDiscountToAResidentialCustomerThatIsNotFrequent() throws Exception {
        customer.setFrequentCustomer("N");
        Order order = submittableOrder(customer, "500.00");
        service.submit(3);
        assertEquals(new BigDecimal("500.00"), order.getTotal());
    }

    @Test
    public void submitDoesNotDiscountWhenTheSubmitFails() throws Exception {
        BusinessCustomer business = businessCustomer("Y");
        Order order = submittableOrder(business, "200.00");
        try {
            service.submit(2);
            fail();
        } catch (OrderModifiedException expected) {
            assertEquals(new BigDecimal("200.00"), order.getTotal());
            assertEquals(Order.Status.OPEN, order.getStatus());
        }
        order.setLineitems(new HashSet<LineItem>());
        try {
            service.submit(3);
            fail();
        } catch (NoLineItemsException expected) {
            assertEquals(new BigDecimal("200.00"), order.getTotal());
        }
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

    @Test
    public void removeLineItemWithQuantityRejectsZeroAndNegativeQuantity() throws Exception {
        product(1, "2.50");
        openOrder(2);
        for (long q : new long[] {0, -1, -5}) {
            try {
                service.removeLineItem(1, 2, q);
                fail("quantity " + q + " must be rejected");
            } catch (InvalidQuantityException expected) {
                // expected
            }
        }
    }

    @Test
    public void removeLineItemWithQuantitySmallerThanLineItemReducesQuantityAndAmount() throws Exception {
        Product p = product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");
        item.setProduct(p);

        Order result = service.removeLineItem(1, 2, 2);

        assertSame(order, result);
        assertEquals(1, result.getLineitems().size());
        assertEquals(3, item.getQuantity());
        assertEquals(new BigDecimal("7.50"), item.getAmount());
        verify(em, never()).remove(item);
    }

    @Test
    public void removeLineItemWithQuantityEqualToLineItemRemovesTheLine() throws Exception {
        Product p = product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");
        item.setProduct(p);

        Order result = service.removeLineItem(1, 2, 5);

        assertSame(order, result);
        assertEquals(0, result.getLineitems().size());
        verify(em).remove(item);
    }

    @Test
    public void removeLineItemWithQuantityLargerThanLineItemRemovesTheLine() throws Exception {
        Product p = product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");
        item.setProduct(p);

        Order result = service.removeLineItem(1, 2, 10);

        assertSame(order, result);
        assertEquals(0, result.getLineitems().size());
        verify(em).remove(item);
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
        address.setAddressLine1("1 Main St");
        address.setCity("Springfield");
        address.setCountry("US");
        address.setZip("12345");
        return address;
    }

    @Test
    public void updateAddressReplacesTheAddressOfTheCustomer() throws Exception {
        Address address = validAddress();
        service.updateAddress(address);
        assertSame(address, customer.getAddress());
    }

    @Test
    public void updateAddressRejectsAMissingOrBlankRequiredFieldAndKeepsTheOldAddress() throws Exception {
        Address old = validAddress();
        customer.setAddress(old);
        String[] fields = {"addressLine1", "city", "country", "zip"};
        for (String field : fields) {
            for (String bad : new String[] {null, "", "   "}) {
                Address address = validAddress();
                switch (field) {
                    case "addressLine1": address.setAddressLine1(bad); break;
                    case "city": address.setCity(bad); break;
                    case "country": address.setCountry(bad); break;
                    default: address.setZip(bad); break;
                }
                try {
                    service.updateAddress(address);
                    fail(field + " = '" + bad + "' must be rejected");
                } catch (IllegalArgumentException expected) {
                    assertTrue(expected.getMessage(), expected.getMessage().contains(field));
                }
                assertSame(old, customer.getAddress());
            }
        }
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
    public void updateAddressRejectsNull() throws Exception {
        try {
            service.updateAddress(null);
            fail();
        } catch (IllegalArgumentException expected) {
            // expected
        }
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

    private HashMap<String, Object> info(String type, String key, Object value) {
        HashMap<String, Object> info = new HashMap<String, Object>();
        if (type != null) {
            info.put("type", type);
        }
        if (key != null) {
            info.put(key, value);
        }
        return info;
    }

    private void assertInfoRejected(HashMap<String, Object> info, String messagePart) throws Exception {
        try {
            service.updateInfo(info);
            fail("expected rejection of " + info);
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(messagePart));
        }
    }

    @Test
    public void updateInfoRejectsAnUnknownOrMissingTypeAndChangesNothing() throws Exception {
        customer.setHouseholdSize((short) 3);
        assertInfoRejected(info("OTHER", "householdSize", 4), "type");
        assertInfoRejected(info("business", "householdSize", 4), "type");
        assertInfoRejected(info(null, "householdSize", 4), "type");
        assertInfoRejected(info("", "householdSize", 4), "type");
        assertEquals(3, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoRejectsATypeThatDoesNotMatchTheCustomer() throws Exception {
        customer.setHouseholdSize((short) 3);
        assertInfoRejected(info("BUSINESS", "description", "wholesale"), "match");
        assertEquals(3, customer.getHouseholdSize());

        BusinessCustomer business = new BusinessCustomer();
        business.setDescription("old");
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 4), "match");
        assertEquals("old", business.getDescription());
    }

    @Test
    public void updateInfoOfABusinessCustomerRejectsAMissingOrTooLongDescription() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        business.setDescription("old");
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("BUSINESS", null, null), "description");
        assertInfoRejected(info("BUSINESS", "description", null), "description");
        assertInfoRejected(info("BUSINESS", "description", new String(new char[201]).replace('\0', 'x')), "description");
        assertEquals("old", business.getDescription());
    }

    @Test
    public void updateInfoOfABusinessCustomerAcceptsADescriptionOf200Characters() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        when(query.getSingleResult()).thenReturn(business);
        String description = new String(new char[200]).replace('\0', 'x');
        service.updateInfo(info("BUSINESS", "description", description));
        assertEquals(description, business.getDescription());
    }

    @Test
    public void updateInfoOfAResidentialCustomerRejectsAMissingOrOutOfRangeHouseholdSize() throws Exception {
        customer.setHouseholdSize((short) 3);
        assertInfoRejected(info("RESIDENTIAL", null, null), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", null), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 0), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 11), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", -1), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 65536 + 4), "householdSize");
        assertInfoRejected(info("RESIDENTIAL", "householdSize", "4"), "householdSize");
        assertEquals(3, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoOfAResidentialCustomerAcceptsTheBoundaryHouseholdSizes() throws Exception {
        service.updateInfo(info("RESIDENTIAL", "householdSize", 1));
        assertEquals(1, customer.getHouseholdSize());
        service.updateInfo(info("RESIDENTIAL", "householdSize", 10));
        assertEquals(10, customer.getHouseholdSize());
    }
}
