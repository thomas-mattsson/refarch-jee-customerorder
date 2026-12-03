package org.pwte.example.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class DomainTest {

    private static LineItemId id(int orderId, int productId) {
        LineItemId id = new LineItemId();
        id.setOrderId(orderId);
        id.setProductId(productId);
        return id;
    }

    @Test
    public void lineItemIdEqualityIsByOrderAndProduct() {
        assertEquals(id(1, 2), id(1, 2));
        assertEquals(id(1, 2).hashCode(), id(1, 2).hashCode());
        assertNotEquals(id(1, 2), id(1, 3));
        assertNotEquals(id(1, 2), id(2, 2));
        assertNotEquals(id(1, 2), null);
        assertNotEquals(id(1, 2), "1-2");
        LineItemId same = id(1, 2);
        assertTrue(same.equals(same));
    }

    @Test
    public void lineItemIdWorksAsAHashKey() {
        Set<LineItemId> ids = new HashSet<LineItemId>();
        ids.add(id(1, 2));
        ids.add(id(1, 2));
        ids.add(id(2, 1));
        assertEquals(2, ids.size());
    }

    @Test
    public void businessCustomerFlagsAreTrueOnlyForY() {
        BusinessCustomer c = new BusinessCustomer();
        assertFalse(c.isVolumeDiscount());
        assertFalse(c.isBusinessPartner());
        c.setVolumeDiscount("Y");
        c.setBusinessPartner("Y");
        assertTrue(c.isVolumeDiscount());
        assertTrue(c.isBusinessPartner());
        c.setVolumeDiscount("N");
        c.setBusinessPartner("y");
        assertFalse(c.isVolumeDiscount());
        assertFalse(c.isBusinessPartner());
    }

    @Test
    public void residentialCustomerFrequentFlagIsTrueOnlyForY() {
        ResidentialCustomer c = new ResidentialCustomer();
        assertFalse(c.isFrequentCustomer());
        c.setFrequentCustomer("Y");
        assertTrue(c.isFrequentCustomer());
        c.setFrequentCustomer("N");
        assertFalse(c.isFrequentCustomer());
        c.setHouseholdSize((short) 3);
        assertEquals(3, c.getHouseholdSize());
    }

    // The JPA callbacks of LineItem keep the order total. They are package private and run by the container.

    private static Order orderWithTotal(String total) {
        Order order = new Order();
        order.setTotal(new BigDecimal(total));
        return order;
    }

    private static LineItem line(Order order, String amount) {
        Product product = new Product();
        product.setName("p");
        LineItem li = new LineItem();
        li.setProduct(product);
        li.setOrder(order);
        li.setAmount(new BigDecimal(amount));
        return li;
    }

    @Test
    public void calculateTotalAddAddsTheAmountAndRoundsToTwoPlaces() {
        Order order = orderWithTotal("10.00");
        line(order, "2.345").calculateTotalAdd();
        assertEquals(new BigDecimal("12.35"), order.getTotal());
    }

    @Test
    public void calculateTotalRemoveSubtractsTheAmount() {
        Order order = orderWithTotal("10.00");
        line(order, "2.50").calculateTotalRemove();
        assertEquals(new BigDecimal("7.50"), order.getTotal());
    }

    @Test
    public void recalculateTotalSumsAllLinesWhenTheItemIsInTheOrder() {
        Order order = orderWithTotal("0");
        LineItem a = line(order, "1.10");
        LineItem b = line(order, "2.20");
        Set<LineItem> items = new HashSet<LineItem>();
        items.add(a);
        items.add(b);
        order.setLineitems(items);
        a.recalculateTotal();
        assertEquals(new BigDecimal("3.30"), order.getTotal());
    }

    @Test
    public void recalculateTotalDoesNothingForAnItemThatIsNotInTheOrder() {
        Order order = orderWithTotal("9.99");
        Set<LineItem> items = new HashSet<LineItem>();
        items.add(line(order, "1.00"));
        order.setLineitems(items);
        line(order, "5.00").recalculateTotal();
        assertEquals(new BigDecimal("9.99"), order.getTotal());
    }

    @Test
    public void recalculateTotalDoesNothingForAnOrderWithoutLines() {
        Order order = orderWithTotal("9.99");
        order.setLineitems(new HashSet<LineItem>());
        line(order, "5.00").recalculateTotal();
        assertEquals(new BigDecimal("9.99"), order.getTotal());
    }
}
