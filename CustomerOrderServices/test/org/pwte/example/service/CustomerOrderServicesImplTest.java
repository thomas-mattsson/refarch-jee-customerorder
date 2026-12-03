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
        customer.setAddress(validAddress());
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

    @Test
    public void addLineItemRejectsMoreThan100UnitsOfOneProductWithoutAnOpenOrder() throws Exception {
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
    public void addLineItemAcceptsExactly100UnitsOfOneProduct() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        LineItem existing = lineItemIn(order, 1, 60, "60");

        service.addLineItem(request(1, 40, 5));

        assertEquals(100, existing.getQuantity());
    }

    @Test
    public void addLineItemRejectsAProductQuantityAbove100AndChangesNothing() throws Exception {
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
    public void addLineItemAcceptsAnOrderTotalOfExactly500() throws Exception {
        product(5, "1");
        Order order = openOrder(5);
        for (int id = 1; id <= 4; id++) {
            lineItemIn(order, id, 100, "100");
        }
        lineItemIn(order, 6, 50, "50");

        Order result = service.addLineItem(request(5, 50, 5));

        assertEquals(6, result.getLineitems().size());
    }

    @Test
    public void addLineItemRejectsAnOrderTotalAbove500AndChangesNothing() throws Exception {
        product(5, "1");
        Order order = openOrder(5);
        for (int id = 1; id <= 4; id++) {
            lineItemIn(order, id, 100, "100");
        }
        lineItemIn(order, 6, 50, "50");
        try {
            service.addLineItem(request(5, 51, 5));
            fail();
        } catch (InvalidQuantityException expected) {
            assertEquals(5, order.getLineitems().size());
            verify(em, never()).persist(any());
        }
    }

    @Test
    public void addLineItemChecksTheVersionBeforeTheMaximumQuantities() throws Exception {
        product(1, "1");
        Order order = openOrder(5);
        lineItemIn(order, 1, 100, "100");
        try {
            service.addLineItem(request(1, 1, 4));
            fail();
        } catch (OrderModifiedException expected) {
            // expected: the version is checked first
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
        lineItemIn(order, 1, 1, "10.00");
        Date before = new Date();

        service.submit(3);

        assertEquals(Order.Status.SUBMITTED, order.getStatus());
        assertNotNull(order.getSubmittedTime());
        assertTrue(!order.getSubmittedTime().before(before));
        assertNull(customer.getOpenOrder());
    }

    private Order setupBusinessOrder(String volumeDiscount, String total) {
        BusinessCustomer business = new BusinessCustomer();
        business.setUser("bob");
        business.setAddress(validAddress());
        business.setVolumeDiscount(volumeDiscount);
        when(query.getSingleResult()).thenReturn(business);
        Order order = new Order();
        order.setStatus(Order.Status.OPEN);
        order.setTotal(new BigDecimal(total));
        order.setVersion(1);
        business.setOpenOrder(order);
        lineItemIn(order, 1, 1, total);
        return order;
    }

    private Order setupResidentialOrder(String frequentCustomer, String total) {
        customer.setFrequentCustomer(frequentCustomer);
        Order order = openOrder(3);
        order.setTotal(new BigDecimal(total));
        lineItemIn(order, 1, 1, total);
        return order;
    }

    @Test
    public void submitAppliesTenPercentDiscountForBusinessCustomerWithVolumeDiscount() throws Exception {
        Order order = setupBusinessOrder("Y", "100.00");
        service.submit(1);
        assertEquals(new BigDecimal("90.00"), order.getTotal());
    }

    @Test
    public void submitAppliesTenPercentDiscountAndRoundsHalfUpForBusinessCustomer() throws Exception {
        Order order = setupBusinessOrder("Y", "150.25");
        service.submit(1);
        assertEquals(new BigDecimal("135.23"), order.getTotal());
    }

    @Test
    public void submitDoesNotDiscountBusinessCustomerOrderBelowOneHundred() throws Exception {
        Order order = setupBusinessOrder("Y", "99.99");
        service.submit(1);
        assertEquals(new BigDecimal("99.99"), order.getTotal());
    }

    @Test
    public void submitDoesNotDiscountBusinessCustomerWithoutVolumeDiscountFlag() throws Exception {
        Order order = setupBusinessOrder("N", "200.00");
        service.submit(1);
        assertEquals(new BigDecimal("200.00"), order.getTotal());
    }

    @Test
    public void submitAppliesFivePercentDiscountForResidentialFrequentCustomer() throws Exception {
        Order order = setupResidentialOrder("Y", "50.00");
        service.submit(3);
        assertEquals(new BigDecimal("47.50"), order.getTotal());
    }

    @Test
    public void submitAppliesFivePercentDiscountAndRoundsHalfUpForResidentialFrequentCustomer() throws Exception {
        Order order = setupResidentialOrder("Y", "55.55");
        service.submit(3);
        assertEquals(new BigDecimal("52.77"), order.getTotal());
    }

    @Test
    public void submitDoesNotDiscountResidentialFrequentCustomerOrderBelowFifty() throws Exception {
        Order order = setupResidentialOrder("Y", "49.99");
        service.submit(3);
        assertEquals(new BigDecimal("49.99"), order.getTotal());
    }

    @Test
    public void submitDoesNotDiscountResidentialCustomerWithoutFrequentCustomerFlag() throws Exception {
        Order order = setupResidentialOrder("N", "100.00");
        service.submit(3);
        assertEquals(new BigDecimal("100.00"), order.getTotal());
    }

    // ------------------------------------------------------------------------- submit minimum and address

    private Order orderWithTotal(String total) {
        Order order = openOrder(3);
        order.setTotal(new BigDecimal(total));
        lineItemIn(order, 1, 1, total);
        return order;
    }

    private void assertSubmitRejected(Order order, String messagePart) throws Exception {
        try {
            service.submit(3);
            fail();
        } catch (InvalidQuantityException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(messagePart));
            assertEquals(Order.Status.OPEN, order.getStatus());
            assertSame(order, customer.getOpenOrder());
            assertNull(order.getSubmittedTime());
        }
    }

    @Test
    public void submitRejectsAnOrderBelowTheMinimumTotal() throws Exception {
        Order order = orderWithTotal("9.99");
        assertSubmitRejected(order, "minimum");
        assertEquals(new BigDecimal("9.99"), order.getTotal());
    }

    @Test
    public void submitAcceptsAnOrderWithExactlyTheMinimumTotal() throws Exception {
        Order order = orderWithTotal("10.00");
        service.submit(3);
        assertEquals(Order.Status.SUBMITTED, order.getStatus());
    }

    @Test
    public void submitRejectsACustomerWithoutAnAddress() throws Exception {
        customer.setAddress(null);
        Order order = orderWithTotal("10.00");
        assertSubmitRejected(order, "address");
    }

    @Test
    public void submitReportsTheMinimumValueWhenBothRulesApply() throws Exception {
        customer.setAddress(null);
        Order order = orderWithTotal("5.00");
        assertSubmitRejected(order, "minimum");
    }

    @Test
    public void submitChecksTheExistingRulesBeforeTheNewOnes() throws Exception {
        customer.setAddress(null);
        Order order = openOrder(3);
        order.setTotal(BigDecimal.ZERO);
        try {
            service.submit(3);
            fail();
        } catch (NoLineItemsException expected) {
            // expected: no line items is reported before the minimum value
        }
        order.setVersion(4);
        try {
            service.submit(3);
            fail();
        } catch (OrderModifiedException expected) {
            // expected: the version is checked before the minimum value
        }
    }

    @Test
    public void submitDoesNotDiscountAnOrderThatIsRejected() throws Exception {
        customer.setFrequentCustomer("Y");
        Order order = orderWithTotal("9.99");
        assertSubmitRejected(order, "minimum");
        assertEquals(new BigDecimal("9.99"), order.getTotal());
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
    public void removeLineItemWithTheSameOrALargerQuantityRemovesTheLine() throws Exception {
        product(1, "2.50");
        product(2, "1");
        Order order = openOrder(2);
        LineItem first = lineItemIn(order, 1, 5, "12.50");
        LineItem second = lineItemIn(order, 2, 3, "3");

        service.removeLineItem(1, 2, 5);
        service.removeLineItem(2, 2, 9);

        assertEquals(0, order.getLineitems().size());
        verify(em).remove(first);
        verify(em).remove(second);
    }

    @Test
    public void removeLineItemWithAQuantityOfZeroOrLessIsRejectedAndChangesNothing() throws Exception {
        product(1, "2.50");
        Order order = openOrder(2);
        LineItem item = lineItemIn(order, 1, 5, "12.50");
        for (long quantity : new long[] {0, -1}) {
            try {
                service.removeLineItem(1, 2, quantity);
                fail();
            } catch (InvalidQuantityException expected) {
                assertEquals(5, item.getQuantity());
                assertEquals(1, order.getLineitems().size());
            }
        }
        verify(em, never()).remove(any());
    }

    @Test
    public void removeLineItemWithAQuantityStillChecksVersionAndLine() throws Exception {
        product(1, "1");
        product(2, "1");
        Order order = openOrder(2);
        lineItemIn(order, 2, 5, "5");
        try {
            service.removeLineItem(1, 1, 1);
            fail();
        } catch (OrderModifiedException expected) {
            // expected
        }
        try {
            service.removeLineItem(1, 2, 1);
            fail();
        } catch (NoLineItemsException expected) {
            // expected
        }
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
    public void updateAddressRejectsAMissingField() throws Exception {
        Address a = validAddress();
        a.setAddressLine1(null);
        assertAddressRejected(a, "addressLine1");
        a = validAddress();
        a.setCity(null);
        assertAddressRejected(a, "city");
        a = validAddress();
        a.setCountry(null);
        assertAddressRejected(a, "country");
        a = validAddress();
        a.setZip(null);
        assertAddressRejected(a, "zip");
    }

    @Test
    public void updateAddressRejectsABlankField() throws Exception {
        Address a = validAddress();
        a.setAddressLine1("  ");
        assertAddressRejected(a, "addressLine1");
        a = validAddress();
        a.setCity("");
        assertAddressRejected(a, "city");
        a = validAddress();
        a.setCountry(" \t");
        assertAddressRejected(a, "country");
        a = validAddress();
        a.setZip("");
        assertAddressRejected(a, "zip");
    }

    @Test
    public void updateAddressAcceptsMissingOptionalFields() throws Exception {
        Address address = validAddress();
        address.setAddressLine2(null);
        address.setState(null);
        service.updateAddress(address);
        assertSame(address, customer.getAddress());
    }

    private HashMap<String, Object> info(String type, String key, Object value) {
        HashMap<String, Object> info = new HashMap<String, Object>();
        if (type != null) info.put("type", type);
        if (key != null) info.put(key, value);
        return info;
    }

    private void assertInfoRejected(HashMap<String, Object> info) throws Exception {
        try {
            service.updateInfo(info);
            fail();
        } catch (IllegalArgumentException e) {
            assertNotNull(e.getMessage());
        }
    }

    @Test
    public void updateInfoRejectsAMissingOrUnknownType() throws Exception {
        assertInfoRejected(info(null, "householdSize", 3));
        assertInfoRejected(info("OTHER", "householdSize", 3));
        assertEquals(0, customer.getHouseholdSize());
    }

    @Test
    public void updateInfoRejectsATypeThatDoesNotMatchTheCustomer() throws Exception {
        assertInfoRejected(info("BUSINESS", "description", "x"));
        BusinessCustomer business = new BusinessCustomer();
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 3));
        assertNull(business.getDescription());
    }

    @Test
    public void updateInfoChecksTheDescriptionOfABusinessCustomer() throws Exception {
        BusinessCustomer business = new BusinessCustomer();
        when(query.getSingleResult()).thenReturn(business);
        assertInfoRejected(info("BUSINESS", null, null));
        StringBuilder tooLong = new StringBuilder();
        for (int i = 0; i < 201; i++) tooLong.append('a');
        assertInfoRejected(info("BUSINESS", "description", tooLong.toString()));
        assertNull(business.getDescription());
        String max = tooLong.substring(1);
        service.updateInfo(info("BUSINESS", "description", max));
        assertEquals(max, business.getDescription());
    }

    @Test
    public void updateInfoChecksTheHouseholdSizeOfAResidentialCustomer() throws Exception {
        assertInfoRejected(info("RESIDENTIAL", null, null));
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 0));
        assertInfoRejected(info("RESIDENTIAL", "householdSize", 11));
        assertEquals(0, customer.getHouseholdSize());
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
