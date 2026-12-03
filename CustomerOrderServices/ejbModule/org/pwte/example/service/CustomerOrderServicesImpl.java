package org.pwte.example.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import javax.annotation.Resource;
import javax.annotation.security.RolesAllowed;
import javax.ejb.SessionContext;
import javax.ejb.Stateless;
import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.Query;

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
import org.pwte.example.exception.OrderAlreadyOpenException;
import org.pwte.example.exception.OrderModifiedException;
import org.pwte.example.exception.OrderNotOpenException;
import org.pwte.example.exception.ProductDoesNotExistException;

@Stateless
@RolesAllowed(value="SecureShopper")
public class CustomerOrderServicesImpl implements CustomerOrderServices {

	private static final long MAX_LINE_ITEM_QUANTITY = 100;
	private static final long MAX_ORDER_QUANTITY = 500;
	private static final BigDecimal MIN_ORDER_TOTAL = new BigDecimal("10.00");

	@PersistenceContext
	protected EntityManager em;
	
	@Resource SessionContext ctx;
	
	public Order addLineItem(LineItem newLineItem)
			throws CustomerDoesNotExistException, OrderNotOpenException,
			ProductDoesNotExistException,GeneralPersistenceException, InvalidQuantityException, OrderModifiedException {
		
		int productId = newLineItem.getProductId();
		long quantity = newLineItem.getQuantity();
		Product product = em.find(Product.class,productId);
		if(quantity <= 0 ) throw new InvalidQuantityException();
		if(product == null) throw new ProductDoesNotExistException();
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = customer.getOpenOrder();
		if(existingOpenOrder != null) checkVersion(existingOpenOrder, newLineItem.getVersion());
		checkMaxQuantities(existingOpenOrder, productId, quantity);
		if(existingOpenOrder == null) existingOpenOrder = openOrder();
		BigDecimal amount = product.getPrice().multiply(new BigDecimal(quantity));
		Set<LineItem> lineItems = existingOpenOrder.getLineitems();
		if (lineItems == null ) lineItems = new HashSet<LineItem>();
		for(LineItem lineItem:lineItems)
		{
			if(lineItem.getProductId() == productId)
			{
				lineItem.setQuantity(lineItem.getQuantity() + quantity);
				lineItem.setAmount(lineItem.getAmount().add(amount));
				return existingOpenOrder;
			}
		}
		
		LineItem lineItem = new LineItem();
		lineItem.setOrderId(existingOpenOrder.getOrderId());
		lineItem.setOrder(existingOpenOrder);
		lineItem.setProductId(product.getProductId());
		lineItem.setAmount(amount);
		lineItem.setProduct(product);
		lineItem.setQuantity(quantity);
		lineItems.add(lineItem);
		existingOpenOrder.setLineitems(lineItems);
		em.persist(lineItem);
		System.out.println("EXITING addLineItem SERVICE -> " + existingOpenOrder.getVersion());
		return existingOpenOrder;
	}

	private void checkVersion(Order order, long version) throws OrderModifiedException {
		if(order.getVersion() != version)
		{
			System.out.println("Version not equal: " + order.getVersion() + "---"+ version);
			throw new OrderModifiedException();
		}
		order.setVersion(version);
	}

	private void checkMaxQuantities(Order order, int productId, long quantity) throws InvalidQuantityException {
		long sameProduct = quantity;
		long total = quantity;
		if(order != null && order.getLineitems() != null)
		{
			for(LineItem lineItem:order.getLineitems())
			{
				total += lineItem.getQuantity();
				if(lineItem.getProductId() == productId) sameProduct += lineItem.getQuantity();
			}
		}
		if(sameProduct > MAX_LINE_ITEM_QUANTITY || total > MAX_ORDER_QUANTITY) throw new InvalidQuantityException();
	}

	public Order openOrder()
			throws CustomerDoesNotExistException, OrderAlreadyOpenException ,GeneralPersistenceException{
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = customer.getOpenOrder();
		if(existingOpenOrder != null)
		{
			throw new OrderAlreadyOpenException();
		}
		
		Order newOrder = new Order();
		newOrder.setCustomer(customer);
		newOrder.setStatus(Order.Status.OPEN);
		System.out.println(newOrder.getStatus());
		newOrder.setTotal(new BigDecimal(0));
		
		em.persist(newOrder);
		
		customer.setOpenOrder(newOrder);
		return newOrder;
	}

	public void submit(long version) throws CustomerDoesNotExistException,
			OrderNotOpenException, NoLineItemsException,GeneralPersistenceException, OrderModifiedException, InvalidQuantityException {
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = openOrderOf(customer, version);
		if(existingOpenOrder.getLineitems() == null || existingOpenOrder.getLineitems().size() <= 0 )
			throw new NoLineItemsException();
		checkSubmitRules(customer, existingOpenOrder);
		
		existingOpenOrder.setStatus(Order.Status.SUBMITTED);
		existingOpenOrder.setSubmittedTime(new Date());
		customer.setOpenOrder(null);
		applyDiscount(customer, existingOpenOrder);
	}

	private Order openOrderOf(AbstractCustomer customer, long version) throws OrderNotOpenException, OrderModifiedException {
		Order order = customer.getOpenOrder();
		if(order == null || order.getStatus() != Order.Status.OPEN) throw new OrderNotOpenException();
		checkVersion(order, version);
		return order;
	}

	private void checkSubmitRules(AbstractCustomer customer, Order order) throws InvalidQuantityException {
		BigDecimal total = order.getTotal();
		if(total == null || total.compareTo(MIN_ORDER_TOTAL) < 0)
			throw new InvalidQuantityException("The order total is less than the minimum of " + MIN_ORDER_TOTAL);
		if(customer.getAddress() == null)
			throw new InvalidQuantityException("The customer has no address");
	}

	private void applyDiscount(AbstractCustomer customer, Order order) {
		BigDecimal total = order.getTotal();
		int percent = discountPercent(customer, total);
		if(percent == 0) return;
		BigDecimal factor = new BigDecimal(100 - percent).movePointLeft(2);
		order.setTotal(total.multiply(factor).setScale(2, RoundingMode.HALF_UP));
	}

	private int discountPercent(AbstractCustomer customer, BigDecimal total) {
		if(total == null) return 0;
		if(customer instanceof BusinessCustomer && ((BusinessCustomer)customer).isVolumeDiscount()
				&& total.compareTo(new BigDecimal("100.00")) >= 0) return 10;
		if(customer instanceof ResidentialCustomer && ((ResidentialCustomer)customer).isFrequentCustomer()
				&& total.compareTo(new BigDecimal("50.00")) >= 0) return 5;
		return 0;
	}

	

	public Order removeLineItem(int productId,long version) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException {
		return removeUnits(productId, version, Long.MAX_VALUE);
	}

	public Order removeLineItem(int productId,long version,long quantity) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException, InvalidQuantityException {
		if(quantity <= 0) throw new InvalidQuantityException();
		return removeUnits(productId, version, quantity);
	}

	private Order removeUnits(int productId,long version,long quantity) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException {
		Product product = em.find(Product.class,productId);
		if(product == null) throw new ProductDoesNotExistException();
		
		Order existingOpenOrder = openOrderOf(loadCustomer(), version);
		Set<LineItem> lineItems = existingOpenOrder.getLineitems();
		for(LineItem lineItem:lineItems)
		{
			if(lineItem.getProductId() != productId) continue;
			if(quantity < lineItem.getQuantity())
			{
				lineItem.setQuantity(lineItem.getQuantity() - quantity);
				lineItem.setAmount(lineItem.getAmount().subtract(product.getPrice().multiply(new BigDecimal(quantity))));
				return existingOpenOrder;
			}
			lineItems.remove(lineItem);
			existingOpenOrder.setLineitems(lineItems);
			em.remove(lineItem);
			return existingOpenOrder;
		}
		throw new NoLineItemsException();
	}
	
	
	
	/*
	public int getCustomerIdForUser()throws CustomerDoesNotExistException
	{
		String user = ctx.getCallerPrincipal().getName();
		Query query = em.createQuery("select c.customerId from AbstractCustomer c where c.user = :user");
		query.setParameter("user", user);
		int customerId = (Integer)query.getSingleResult();
		return customerId;
	}
	
	*/
	
	public AbstractCustomer loadCustomer() throws CustomerDoesNotExistException,GeneralPersistenceException {
		String user = ctx.getCallerPrincipal().getName();
		Query query = em.createQuery("select c from AbstractCustomer c where c.user = :user");
		query.setParameter("user", user);
		return (AbstractCustomer)query.getSingleResult();
	}
	/*
	private AbstractCustomer loadCustomer(int customerId) throws CustomerDoesNotExistException,GeneralPersistenceException {
		AbstractCustomer customer = em.find(AbstractCustomer.class, customerId);
		if(customer == null) throw new CustomerDoesNotExistException();
		//Instance Security Check
		if(ctx.getCallerPrincipal().getName().equals(customer.getUser())) return customer;
		else throw new CustomerDoesNotExistException();
	}*/

	public Set<Order> loadCustomerHistory()
			throws CustomerDoesNotExistException,GeneralPersistenceException {
		AbstractCustomer customer = loadCustomer();
		return customer.getOrders();
	}
	
	public Date getOrderHistoryLastUpdatedTime()
	{
		String user = ctx.getCallerPrincipal().getName();
		Query query = em.createQuery("select MAX(o.submittedTime) from Order o join  o.customer c where c.user = :user");
		query.setParameter("user", user);
		return (Date)query.getSingleResult();
	}

	public void updateAddress(Address address)
			throws CustomerDoesNotExistException, GeneralPersistenceException {
		validateAddress(address);
		AbstractCustomer customer = loadCustomer();
		customer.setAddress(address);
	}

	private void validateAddress(Address address) {
		if(address == null) throw new IllegalArgumentException("address is missing");
		requireText("addressLine1", address.getAddressLine1());
		requireText("city", address.getCity());
		requireText("country", address.getCountry());
		requireText("zip", address.getZip());
	}

	private void requireText(String field, String value) {
		if(value == null || value.trim().length() == 0)
			throw new IllegalArgumentException(field + " is missing or blank");
	}
	
	
	public void updateInfo(HashMap<String, Object> info)throws GeneralPersistenceException, CustomerDoesNotExistException
	{
		Object type = info == null ? null : info.get("type");
		if(!"BUSINESS".equals(type) && !"RESIDENTIAL".equals(type))
			throw new IllegalArgumentException("type must be BUSINESS or RESIDENTIAL");
		AbstractCustomer customer = loadCustomer();
		if("BUSINESS".equals(type))
		{
			if(!(customer instanceof BusinessCustomer))
				throw new IllegalArgumentException("type BUSINESS does not match the customer");
			String description = validDescription(info.get("description"));
			((BusinessCustomer)customer).setDescription(description);
		}
		else
		{
			if(!(customer instanceof ResidentialCustomer))
				throw new IllegalArgumentException("type RESIDENTIAL does not match the customer");
			short size = validHouseholdSize(info.get("householdSize"));
			((ResidentialCustomer)customer).setHouseholdSize(size);
		}
	}

	private String validDescription(Object value) {
		if(!(value instanceof String) || ((String)value).trim().length() == 0)
			throw new IllegalArgumentException("description is missing");
		if(((String)value).length() > 200)
			throw new IllegalArgumentException("description is longer than 200 characters");
		return (String)value;
	}

	private short validHouseholdSize(Object value) {
		if(!(value instanceof Number))
			throw new IllegalArgumentException("householdSize is missing");
		long size = ((Number)value).longValue();
		if(size < 1 || size > 10)
			throw new IllegalArgumentException("householdSize must be between 1 and 10");
		return (short)size;
	}

}
