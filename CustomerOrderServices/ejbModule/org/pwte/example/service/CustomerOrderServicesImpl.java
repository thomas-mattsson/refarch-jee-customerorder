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
import org.pwte.example.exception.OrderNotSubmittableException;
import org.pwte.example.exception.ProductDoesNotExistException;

@Stateless
@RolesAllowed(value="SecureShopper")
public class CustomerOrderServicesImpl implements CustomerOrderServices {

	@PersistenceContext
	protected EntityManager em;
	
	@Resource SessionContext ctx;
	
	static final long MAX_QUANTITY_PER_LINE_ITEM = 100;
	static final long MAX_QUANTITY_PER_ORDER = 500;
	static final BigDecimal VOLUME_DISCOUNT_THRESHOLD = new BigDecimal("100.00");
	static final BigDecimal VOLUME_DISCOUNT_RATE = new BigDecimal("0.10");
	static final BigDecimal FREQUENT_CUSTOMER_THRESHOLD = new BigDecimal("50.00");
	static final BigDecimal FREQUENT_CUSTOMER_RATE = new BigDecimal("0.05");
	static final BigDecimal MINIMUM_ORDER_TOTAL = new BigDecimal("10.00");
	static final int MAX_DESCRIPTION_LENGTH = 200;
	static final int MIN_HOUSEHOLD_SIZE = 1;
	static final int MAX_HOUSEHOLD_SIZE = 10;
	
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
		if(existingOpenOrder != null)
		{
			if(existingOpenOrder.getVersion() != newLineItem.getVersion())
			{
				System.out.println("Version not equal: " + existingOpenOrder.getVersion() + "---"+ newLineItem.getVersion());
				throw new OrderModifiedException();
			}
		}
		
		// Maximum quantities; checked before anything is changed or an order is opened.
		long quantityOfProduct = quantity;
		long quantityInOrder = quantity;
		if(existingOpenOrder != null && existingOpenOrder.getLineitems() != null)
		{
			for(LineItem lineItem:existingOpenOrder.getLineitems())
			{
				quantityInOrder += lineItem.getQuantity();
				if(lineItem.getProductId() == productId) quantityOfProduct += lineItem.getQuantity();
			}
		}
		if(quantityOfProduct > MAX_QUANTITY_PER_LINE_ITEM) throw new InvalidQuantityException();
		if(quantityInOrder > MAX_QUANTITY_PER_ORDER) throw new InvalidQuantityException();
		
		if(existingOpenOrder == null)
		{
			existingOpenOrder = openOrder();
		}
		else
		{
			existingOpenOrder.setVersion(newLineItem.getVersion());
		}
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
			OrderNotOpenException, NoLineItemsException,GeneralPersistenceException, OrderModifiedException, OrderNotSubmittableException {
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = customer.getOpenOrder();
		if(existingOpenOrder == null || existingOpenOrder.getStatus() != Order.Status.OPEN)
		{
			throw new OrderNotOpenException();
		}
		else
		{
			if(existingOpenOrder.getVersion() != version)
			{
				throw new OrderModifiedException();
			}
			else
			{
				existingOpenOrder.setVersion(version);
			}
		}
		if(existingOpenOrder.getLineitems() == null || existingOpenOrder.getLineitems().size() <= 0 )
			throw new NoLineItemsException();
		if(existingOpenOrder.getTotal() == null || existingOpenOrder.getTotal().compareTo(MINIMUM_ORDER_TOTAL) < 0)
			throw new OrderNotSubmittableException("The total of the order is less than the minimum of " + MINIMUM_ORDER_TOTAL);
		if(customer.getAddress() == null)
			throw new OrderNotSubmittableException("The customer has no address");
		
		existingOpenOrder.setStatus(Order.Status.SUBMITTED);
		existingOpenOrder.setSubmittedTime(new Date());
		customer.setOpenOrder(null);
		applyDiscount(customer, existingOpenOrder);
	}

	private void applyDiscount(AbstractCustomer customer, Order order)
	{
		BigDecimal total = order.getTotal();
		BigDecimal rate = null;
		if(customer instanceof BusinessCustomer && ((BusinessCustomer)customer).isVolumeDiscount()
				&& total.compareTo(VOLUME_DISCOUNT_THRESHOLD) >= 0)
		{
			rate = VOLUME_DISCOUNT_RATE;
		}
		else if(customer instanceof ResidentialCustomer && ((ResidentialCustomer)customer).isFrequentCustomer()
				&& total.compareTo(FREQUENT_CUSTOMER_THRESHOLD) >= 0)
		{
			rate = FREQUENT_CUSTOMER_RATE;
		}
		if(rate != null)
		{
			order.setTotal(total.subtract(total.multiply(rate)).setScale(2, RoundingMode.HALF_UP));
		}
	}

	

	public Order removeLineItem(int productId,long version) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException {
		try {
			return removeLineItem(productId, version, Long.MAX_VALUE);
		} catch (InvalidQuantityException e) {
			throw new IllegalStateException(e);
		}
	}

	public Order removeLineItem(int productId,long version,long quantity) throws CustomerDoesNotExistException, OrderNotOpenException, ProductDoesNotExistException, NoLineItemsException, GeneralPersistenceException, OrderModifiedException, InvalidQuantityException {
		if(quantity <= 0) throw new InvalidQuantityException();
		Product product = em.find(Product.class,productId);
		if(product == null) throw new ProductDoesNotExistException();
		
		AbstractCustomer customer = loadCustomer();
		Order existingOpenOrder = customer.getOpenOrder();
		if(existingOpenOrder == null || existingOpenOrder.getStatus() != Order.Status.OPEN)
		{
			throw new OrderNotOpenException();
		}
		else
		{
			if(existingOpenOrder.getVersion() != version)
			{
				throw new OrderModifiedException();
			}
			else
			{
				existingOpenOrder.setVersion(version);
			}
		}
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
		if(address == null) throw new IllegalArgumentException("address is missing");
		requireText("addressLine1", address.getAddressLine1());
		requireText("city", address.getCity());
		requireText("country", address.getCountry());
		requireText("zip", address.getZip());
		AbstractCustomer customer = loadCustomer();
		customer.setAddress(address);
	}
	
	private static void requireText(String field, String value)
	{
		if(value == null || value.trim().isEmpty())
			throw new IllegalArgumentException(field + " is missing or blank");
	}
	
	
	public void updateInfo(HashMap<String, Object> info)throws GeneralPersistenceException, CustomerDoesNotExistException
	{
		if(info == null) throw new IllegalArgumentException("info is missing");
		Object type = info.get("type");
		boolean business = "BUSINESS".equals(type);
		if(!business && !"RESIDENTIAL".equals(type))
			throw new IllegalArgumentException("type must be BUSINESS or RESIDENTIAL but was " + type);
		
		AbstractCustomer customer = loadCustomer();
		if(business != (customer instanceof BusinessCustomer) || !business && !(customer instanceof ResidentialCustomer))
			throw new IllegalArgumentException("type " + type + " does not match the type of the customer");
		
		if(business)
		{
			Object description = info.get("description");
			if(!(description instanceof String) || ((String)description).trim().isEmpty())
				throw new IllegalArgumentException("description is missing");
			if(((String)description).length() > MAX_DESCRIPTION_LENGTH)
				throw new IllegalArgumentException("description is longer than " + MAX_DESCRIPTION_LENGTH + " characters");
			((BusinessCustomer)customer).setDescription((String)description);
		}
		else
		{
			Object size = info.get("householdSize");
			if(!(size instanceof Number))
				throw new IllegalArgumentException("householdSize is missing");
			double value = ((Number)size).doubleValue();
			if(value < MIN_HOUSEHOLD_SIZE || value > MAX_HOUSEHOLD_SIZE || value != Math.floor(value))
				throw new IllegalArgumentException("householdSize must be a whole number between "
						+ MIN_HOUSEHOLD_SIZE + " and " + MAX_HOUSEHOLD_SIZE);
			((ResidentialCustomer)customer).setHouseholdSize(((Number)size).shortValue());
		}
	}

}
