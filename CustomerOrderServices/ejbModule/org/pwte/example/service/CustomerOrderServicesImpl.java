package org.pwte.example.service;

import java.math.BigDecimal;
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

	@PersistenceContext
	protected EntityManager em;
	
	@Resource SessionContext ctx;

	private static final long MAX_LINE_ITEM_QUANTITY = 100;
	private static final long MAX_ORDER_QUANTITY = 500;
	private static final BigDecimal MIN_ORDER_TOTAL = new BigDecimal("10.00");
	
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
		long sameProduct = 0;
		long total = 0;
		if(order != null && order.getLineitems() != null)
		{
			for(LineItem lineItem:order.getLineitems())
			{
				total += lineItem.getQuantity();
				if(lineItem.getProductId() == productId) sameProduct += lineItem.getQuantity();
			}
		}
		if(sameProduct + quantity > MAX_LINE_ITEM_QUANTITY || total + quantity > MAX_ORDER_QUANTITY)
			throw new InvalidQuantityException();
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

	private void checkOpenOrder(Order order, long version) throws OrderNotOpenException, OrderModifiedException {
		if(order == null || order.getStatus() != Order.Status.OPEN) throw new OrderNotOpenException();
		checkVersion(order, version);
	}

	private void checkSubmitRules(AbstractCustomer customer, Order order) throws InvalidQuantityException {
		BigDecimal total = order.getTotal();
		if(total == null || total.compareTo(MIN_ORDER_TOTAL) < 0)
			throw new InvalidQuantityException("order total " + total + " is less than the minimum of " + MIN_ORDER_TOTAL);
		if(customer.getAddress() == null)
			throw new InvalidQuantityException("customer has no address");
	}

	public void submit(long version) throws CustomerDoesNotExistException,
			OrderNotOpenException, NoLineItemsException,GeneralPersistenceException, InvalidQuantityException, OrderModifiedException {
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = customer.getOpenOrder();
		checkOpenOrder(existingOpenOrder, version);
		if(existingOpenOrder.getLineitems() == null || existingOpenOrder.getLineitems().size() <= 0 )
			throw new NoLineItemsException();
		checkSubmitRules(customer, existingOpenOrder);
		
		applyDiscount(customer, existingOpenOrder);
		existingOpenOrder.setStatus(Order.Status.SUBMITTED);
		existingOpenOrder.setSubmittedTime(new Date());
		customer.setOpenOrder(null);
	}

	private void applyDiscount(AbstractCustomer customer, Order order) {
		BigDecimal total = order.getTotal();
		if (total == null) return;
		if (customer instanceof BusinessCustomer && ((BusinessCustomer) customer).isVolumeDiscount()) {
			if (total.compareTo(new BigDecimal("100")) >= 0) {
				order.setTotal(total.multiply(new BigDecimal("0.90")).setScale(2, BigDecimal.ROUND_HALF_UP));
			}
		} else if (customer instanceof ResidentialCustomer && ((ResidentialCustomer) customer).isFrequentCustomer()) {
			if (total.compareTo(new BigDecimal("50")) >= 0) {
				order.setTotal(total.multiply(new BigDecimal("0.95")).setScale(2, BigDecimal.ROUND_HALF_UP));
			}
		}
	}

	

	public Order removeLineItem(int productId,long version) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException {
		return removeQuantity(productId, version, Long.MAX_VALUE);
	}

	public Order removeLineItem(int productId,long version,long quantity) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, InvalidQuantityException, OrderModifiedException {
		if(quantity <= 0) throw new InvalidQuantityException();
		return removeQuantity(productId, version, quantity);
	}

	private Order removeQuantity(int productId,long version,long quantity) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException {
		Product product = em.find(Product.class,productId);
		if(product == null) throw new ProductDoesNotExistException();
		
		Order existingOpenOrder = loadCustomer().getOpenOrder();
		checkOpenOrder(existingOpenOrder, version);
		Set<LineItem> lineItems = existingOpenOrder.getLineitems();
		for(LineItem lineItem:lineItems)
		{
			if(lineItem.getProductId() == productId)
			{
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
		if(address == null) throw new IllegalArgumentException("address is required");
		requireText("addressLine1", address.getAddressLine1());
		requireText("city", address.getCity());
		requireText("country", address.getCountry());
		requireText("zip", address.getZip());
	}

	private void requireText(String field, String value) {
		if(value == null || value.trim().length() == 0)
			throw new IllegalArgumentException(field + " is required");
	}
	
	
	public void updateInfo(HashMap<String, Object> info)throws GeneralPersistenceException, CustomerDoesNotExistException
	{
		AbstractCustomer customer = loadCustomer();
		validateInfo(info, customer);
		if(info.get("type").equals("BUSINESS"))
		{
			((BusinessCustomer)customer).setDescription((String)info.get("description"));
		}
		else
		{
			((ResidentialCustomer)customer).setHouseholdSize(((Number)info.get("householdSize")).shortValue());
		}
	}

	private void validateInfo(HashMap<String, Object> info, AbstractCustomer customer) {
		Object type = info == null ? null : info.get("type");
		if("BUSINESS".equals(type)) validateBusinessInfo(info, customer);
		else if("RESIDENTIAL".equals(type)) validateResidentialInfo(info, customer);
		else throw new IllegalArgumentException("type must be BUSINESS or RESIDENTIAL");
	}

	private void validateBusinessInfo(HashMap<String, Object> info, AbstractCustomer customer) {
		if(!(customer instanceof BusinessCustomer))
			throw new IllegalArgumentException("type BUSINESS does not match the logged-in customer");
		Object description = info.get("description");
		if(!(description instanceof String) || ((String)description).length() > 200)
			throw new IllegalArgumentException("description is required and must have at most 200 characters");
	}

	private void validateResidentialInfo(HashMap<String, Object> info, AbstractCustomer customer) {
		if(!(customer instanceof ResidentialCustomer))
			throw new IllegalArgumentException("type RESIDENTIAL does not match the logged-in customer");
		Object size = info.get("householdSize");
		if(!(size instanceof Number) || ((Number)size).intValue() < 1 || ((Number)size).intValue() > 10)
			throw new IllegalArgumentException("householdSize is required and must be between 1 and 10");
	}

}
