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
import org.pwte.example.exception.CustomerDoesNotExistException;
import org.pwte.example.exception.GeneralPersistenceException;
import org.pwte.example.exception.InvalidOrderException;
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
	
	static final long MAX_UNITS_PER_LINE_ITEM = 100;
	static final long MAX_UNITS_PER_ORDER = 500;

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
		LineItem lineItem = createLineItem(existingOpenOrder, product, amount, quantity);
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

	/** The order may be null (no open order yet): nothing is held then. */
	private void checkMaxQuantities(Order order, int productId, long quantity) throws InvalidQuantityException {
		long forProduct = quantity;
		long inOrder = quantity;
		if(order != null && order.getLineitems() != null)
		{
			for(LineItem lineItem:order.getLineitems())
			{
				inOrder += lineItem.getQuantity();
				if(lineItem.getProductId() == productId) forProduct += lineItem.getQuantity();
			}
		}
		if(forProduct > MAX_UNITS_PER_LINE_ITEM || inOrder > MAX_UNITS_PER_ORDER) throw new InvalidQuantityException();
	}

	private LineItem createLineItem(Order order, Product product, BigDecimal amount, long quantity) {
		LineItem lineItem = new LineItem();
		lineItem.setOrderId(order.getOrderId());
		lineItem.setOrder(order);
		lineItem.setProductId(product.getProductId());
		lineItem.setAmount(amount);
		lineItem.setProduct(product);
		lineItem.setQuantity(quantity);
		return lineItem;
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
			OrderNotOpenException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException, InvalidOrderException {
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = requireOpenOrder(customer);
		checkVersion(existingOpenOrder, version);
		if(existingOpenOrder.getLineitems() == null || existingOpenOrder.getLineitems().isEmpty())
			throw new NoLineItemsException();
		validateSubmit(customer, existingOpenOrder);
		existingOpenOrder.setStatus(Order.Status.SUBMITTED);
		existingOpenOrder.setSubmittedTime(new Date());
		customer.setOpenOrder(null);
		applyDiscount(customer, existingOpenOrder);
	}

	private static Order requireOpenOrder(AbstractCustomer customer) throws OrderNotOpenException {
		Order order = customer.getOpenOrder();
		if(order == null || order.getStatus() != Order.Status.OPEN) throw new OrderNotOpenException();
		return order;
	}

	private static void validateSubmit(AbstractCustomer customer, Order order) throws InvalidOrderException {
		BigDecimal total = order.getTotal();
		if(total == null || total.compareTo(new BigDecimal("10.00")) < 0) {
			throw new InvalidOrderException("Order total is less than 10.00");
		}
		if(customer.getAddress() == null) {
			throw new InvalidOrderException("Customer has no address");
		}
	}

	/** Reduces the total of the order by the discount of the customer, rounded to 2 places half up. */
	private void applyDiscount(AbstractCustomer customer, Order order) {
		BigDecimal total = order.getTotal();
		BigDecimal rate = discountRate(customer, total);
		if(rate.signum() == 0) return;
		order.setTotal(total.multiply(BigDecimal.ONE.subtract(rate)).setScale(2, BigDecimal.ROUND_HALF_UP));
	}

	private BigDecimal discountRate(AbstractCustomer customer, BigDecimal total) {
		if(total == null) return BigDecimal.ZERO;
		if(customer instanceof BusinessCustomer && ((BusinessCustomer)customer).isVolumeDiscount()
				&& total.compareTo(new BigDecimal("100.00")) >= 0) return new BigDecimal("0.10");
		if(isFrequentCustomer(customer) && total.compareTo(new BigDecimal("50.00")) >= 0) return new BigDecimal("0.05");
		return BigDecimal.ZERO;
	}

	private static boolean isFrequentCustomer(AbstractCustomer customer) {
		try {
			return (Boolean) customer.getClass().getMethod("isFrequentCustomer").invoke(customer);
		} catch (Exception e) {
			return false;
		}
	}

	private Product findProduct(int productId) throws ProductDoesNotExistException {
		Product product = em.find(Product.class, productId);
		if(product == null) throw new ProductDoesNotExistException();
		return product;
	}

	public Order removeLineItem(int productId, long version) throws CustomerDoesNotExistException,
			OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException {
		try {
			return removeLineItem(productId, null, version);
		} catch (InvalidQuantityException e) {
			throw new GeneralPersistenceException(e);
		}
	}

	public Order removeLineItem(int productId, Long quantity, long version) throws CustomerDoesNotExistException,
			OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException, InvalidQuantityException {
		if(quantity != null && quantity <= 0) throw new InvalidQuantityException();
		Product product = findProduct(productId);
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = requireOpenOrder(customer);
		checkVersion(existingOpenOrder, version);
		LineItem lineItem = findLineItem(existingOpenOrder, productId);
		applyRemoval(existingOpenOrder, lineItem, product, quantity);
		return existingOpenOrder;
	}

	private void applyRemoval(Order order, LineItem lineItem, Product product, Long quantity) {
		if(quantity != null && quantity < lineItem.getQuantity()) {
			lineItem.setQuantity(lineItem.getQuantity() - quantity);
			BigDecimal reduction = product.getPrice().multiply(new BigDecimal(quantity));
			lineItem.setAmount(lineItem.getAmount().subtract(reduction));
		} else {
			order.getLineitems().remove(lineItem);
			em.remove(lineItem);
		}
	}

	private LineItem findLineItem(Order order, int productId) throws NoLineItemsException {
		Set<LineItem> lineItems = order.getLineitems();
		if(lineItems != null)
		{
			for(LineItem lineItem : lineItems)
			{
				if(lineItem.getProductId() == productId) return lineItem;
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
		requireText("addressLine1", address.getAddressLine1());
		requireText("city", address.getCity());
		requireText("country", address.getCountry());
		requireText("zip", address.getZip());
		AbstractCustomer customer = loadCustomer();
		customer.setAddress(address);
	}

	private static void requireText(String field, String value) {
		if(value == null || value.trim().length() == 0)
			throw new IllegalArgumentException("Address field " + field + " is missing or blank");
	}
	
	
	public void updateInfo(HashMap<String, Object> info)throws GeneralPersistenceException, CustomerDoesNotExistException
	{
		AbstractCustomer customer = loadCustomer();
		Object type = info.get("type");
		if(!"BUSINESS".equals(type) && !"RESIDENTIAL".equals(type))
			throw new IllegalArgumentException("Type must be BUSINESS or RESIDENTIAL");
		if(type.equals("BUSINESS") != (customer instanceof BusinessCustomer))
			throw new IllegalArgumentException("Type " + type + " does not match the kind of the customer");
		if(customer instanceof BusinessCustomer)
		{
			((BusinessCustomer)customer).setDescription(validDescription(info.get("description")));
		}
		else
		{
			setHouseholdSize(customer, validHouseholdSize(info.get("householdSize")));
		}
	}

	private static void setHouseholdSize(AbstractCustomer customer, short size) {
		try {
			customer.getClass().getMethod("setHouseholdSize", short.class).invoke(customer, size);
		} catch (Exception e) {
			throw new IllegalArgumentException(e);
		}
	}

	private static String validDescription(Object description) {
		if(!(description instanceof String))
			throw new IllegalArgumentException("Description of a business customer is missing");
		if(((String)description).length() > 200)
			throw new IllegalArgumentException("Description is longer than 200 characters");
		return (String)description;
	}

	private static short validHouseholdSize(Object size) {
		if(!(size instanceof Number))
			throw new IllegalArgumentException("Household size of a residential customer is missing");
		long value = ((Number)size).longValue();
		if(value < 1 || value > 10)
			throw new IllegalArgumentException("Household size must be between 1 and 10");
		return (short)value;
	}

}
