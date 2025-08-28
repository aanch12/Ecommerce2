package controller;

import entity.Order;
import entity.OrderItem;
import entity.Product;
import entity.User;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.support.SessionStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import repository.OrderRepository;
import repository.ProductRepository;
import repository.UserRepository;
import service.EmailService;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/user")
@SessionAttributes("cart")
public class UserController {

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private EmailService emailService;

    @Autowired
    private OrderRepository orderRepository;

    // Initialize cart in session
    @ModelAttribute("cart")
    public List<Product> cart() {
        return new ArrayList<>();
    }

    @GetMapping("/dashboard")
    public String userDashboard(Model model) {
        model.addAttribute("products", productRepository.findAll());
        return "user-dashboard";
    }

    @GetMapping("/add-to-cart/{id}")
    public String addToCart(@PathVariable Long id, @ModelAttribute("cart") List<Product> cart,
                            HttpSession session,
                            RedirectAttributes redirectAttributes) {
        Product product = productRepository.findById(id).orElse(null);

        if (product != null) {
// Get or initialize a temporary stock map in session
            Map<Long, Integer> reservedStock = (Map<Long, Integer>) session.getAttribute("reservedStock");
            if (reservedStock == null) {
                reservedStock = new HashMap<>();
            }

            int alreadyReserved = reservedStock.getOrDefault(product.getId(), 0);

// Check against real stock in DB
            if (alreadyReserved < product.getStock()) {
                cart.add(product); // Add to cart visually

// Reserve 1 quantity (not save in DB)
                reservedStock.put(product.getId(), alreadyReserved + 1);
                session.setAttribute("reservedStock", reservedStock);

                redirectAttributes.addFlashAttribute("success", "Product added to cart.");
            } else {
                redirectAttributes.addFlashAttribute("error", "Product is out of stock.");
            }
        }

        return "redirect:/user/dashboard";
    }


    @GetMapping("/cart")
    public String viewCart(@ModelAttribute("cart") List<Product> cart, Model model) {
        double total = cart.stream().mapToDouble(Product::getPrice).sum();
        model.addAttribute("cart", cart);
        model.addAttribute("total", total);
        return "cart";
    }

    @GetMapping("/cart/remove/{index}")
    public String removeItem(@PathVariable int index, @ModelAttribute("cart") List<Product> cart,
                             HttpSession session) {
        if (index >= 0 && index < cart.size()) {
            Product removedProduct = cart.remove(index);

// Restore reserved stock in session
            Map<Long, Integer> reservedStock = (Map<Long, Integer>) session.getAttribute("reservedStock");
            if (reservedStock == null) {
                reservedStock = new HashMap<>();
            }

            Long productId = removedProduct.getId();
            int reservedQty = reservedStock.getOrDefault(productId, 0);

            if (reservedQty > 0) {
                reservedStock.put(productId, reservedQty - 1);
            }

// Update session
            session.setAttribute("reservedStock", reservedStock);
        }

        return "redirect:/user/cart";
    }


    @PostMapping("/checkout")
    public String checkout(@ModelAttribute("cart") List<Product> cart,
                           Authentication authentication,
                           SessionStatus sessionStatus) {

        // ✅ Create a new order
        Order order = new Order();
        order.setOrderDate(LocalDateTime.now()); // requires import java.time.LocalDateTime
        order.setItems(new ArrayList<>());       // initialize empty items list

        // Set the logged-in user
        UserRepository userRepository = null;
        User user = userRepository.findByEmail(authentication.getName())
                .orElseThrow(() -> new RuntimeException("User not found"));
        order.setUser(user);

        double total = 0.0;

        // Loop through cart items
        for (Product dbProduct : cart) {
            // Decrement stock
            dbProduct.setStock(dbProduct.getStock() - 1);
            productRepository.save(dbProduct);

            // Create order item
            OrderItem item = new OrderItem();
            item.setProduct(dbProduct);
            item.setPrice(dbProduct.getPrice());
            item.setQuantity(1);      // default quantity = 1
            item.setOrder((jakarta.persistence.criteria.Order) order);     // ✅ now order is defined

            // Add to order
            total += dbProduct.getPrice();
            order.getItems().add(item);
        }

        // Set total amount
        order.setTotalAmount(total);

        // Save order (cascades items if mapping is correct)
        orderRepository.save(order);

        // ✅ Clear cart
        sessionStatus.setComplete();

        // ✅ Send email confirmation
        emailService.sendOrderEmail(
                authentication.getName(),
                "Order Confirmation",
                "Your order has been placed successfully! Total: $" + total
        );

        return "redirect:/user/orders"; // redirect to orders page
    }


    @GetMapping("/orders")
    public String userOrders(Model model, Authentication authentication) {
        List<Order> orders = orderRepository.findByUserEmail(authentication.getName());
        model.addAttribute("orders", orders);
        return "order-history";
    }
}
