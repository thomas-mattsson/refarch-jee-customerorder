package org.pwte.example.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.Query;

import org.junit.Before;
import org.junit.Test;
import org.pwte.example.domain.Category;
import org.pwte.example.domain.Product;
import org.pwte.example.exception.CategoryDoesNotExist;
import org.pwte.example.exception.ProductDoesNotExistException;

public class ProductSearchServiceImplTest {

    private ProductSearchServiceImpl service;
    private EntityManager em;

    @Before
    public void setUp() {
        service = new ProductSearchServiceImpl();
        em = mock(EntityManager.class);
        service.em = em;
    }

    @Test
    public void loadCategoryReturnsTheCategory() throws Exception {
        Category category = new Category();
        when(em.find(Category.class, 3)).thenReturn(category);
        assertSame(category, service.loadCategory(3));
    }

    @Test(expected = CategoryDoesNotExist.class)
    public void loadCategoryFailsForAnUnknownCategory() throws Exception {
        service.loadCategory(3);
    }

    @Test
    public void loadProductReturnsTheProduct() throws Exception {
        Product product = new Product();
        when(em.find(Product.class, 8)).thenReturn(product);
        assertSame(product, service.loadProduct(8));
    }

    @Test(expected = ProductDoesNotExistException.class)
    public void loadProductFailsForAnUnknownProduct() throws Exception {
        service.loadProduct(8);
    }

    @Test
    public void loadProductsByCategoryUsesTheCategoryForBothParameters() {
        Query query = mock(Query.class);
        List<Product> products = Arrays.asList(new Product(), new Product());
        when(em.createNamedQuery("product.by.cat.or.sub")).thenReturn(query);
        when(query.getResultList()).thenReturn(products);

        assertSame(products, service.loadProductsByCategory(5));

        verify(query).setParameter(1, 5);
        verify(query).setParameter(2, 5);
    }

    @Test
    public void getTopLevelCategoriesReturnsTheResultOfTheNamedQuery() {
        Query query = mock(Query.class);
        List<Category> categories = Arrays.asList(new Category());
        when(em.createNamedQuery("top.level.category")).thenReturn(query);
        when(query.getResultList()).thenReturn(categories);
        assertEquals(1, service.getTopLevelCategories().size());
    }
}
