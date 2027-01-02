package pl.ecommanager.orders.api;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.ecommanager.integrations.channel.SalesChannelException;
import pl.ecommanager.orders.service.OrderNotFoundException;
import pl.ecommanager.orders.service.OrderService;
import pl.ecommanager.orders.service.OrderStockSync;

@RestController
@RequestMapping("/api/orders")
class OrderController {
    record OrderList(int reservationHours, int pending, List<OrderService.OrderView> orders) {
    }

    record ImportResponse(int fetched, int added, int removed, int unknownOffers, int stocksSent,
            List<String> problems) {
    }

    record PurchaseResponse(OrderService.OrderView order, int stocksSent, List<String> problems) {
    }

    private final OrderService orders;
    private final OrderStockSync stock;

    OrderController(OrderService orders, OrderStockSync stock) {
        this.orders = orders;
        this.stock = stock;
    }

    @GetMapping
    OrderList list() {
        List<OrderService.OrderView> all = orders.list();
        int pending = (int) all.stream().filter(o -> o.state() == OrderService.State.PENDING).count();
        return new OrderList((int) orders.reservationWindow().toHours(), pending, all);
    }

    /** Pobiera zamówienia z kanału i od razu przelicza stan ofert, których dotyczą rezerwacje. */
    @PostMapping("/import")
    ImportResponse importOrders() {
        OrderService.ImportResult result = orders.importOrders();
        OrderStockSync.Result sent = stock.pushForSuppliers(orders.recentSupplierIds(), List.of());
        return new ImportResponse(result.fetched(), result.added(), result.removed(), result.unknownOffers(),
                sent.sent(), java.util.stream.Stream.concat(result.problems().stream(), sent.problems().stream())
                        .toList());
    }

    @PostMapping("/{id}/purchase")
    PurchaseResponse purchased(@PathVariable Long id) {
        return respond(orders.purchased(id, true));
    }

    @DeleteMapping("/{id}/purchase")
    PurchaseResponse undo(@PathVariable Long id) {
        return respond(orders.purchased(id, false));
    }

    /** Zmiana rezerwacji zmienia stan oferty; błąd wysyłki nie cofa oznaczenia, tylko jest zgłaszany. */
    private PurchaseResponse respond(OrderService.OrderView order) {
        List<Long> suppliers = order.components().stream().map(OrderService.ComponentView::supplierOfferId).toList();
        OrderStockSync.Result sent = stock.pushForSuppliers(suppliers, List.of(order.salesOfferId()));
        return new PurchaseResponse(order, sent.sent(), sent.problems());
    }

    @ExceptionHandler(OrderNotFoundException.class)
    ResponseEntity<Map<String, String>> unknown(OrderNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(SalesChannelException.class)
    ResponseEntity<Map<String, String>> channelError(SalesChannelException e) {
        boolean auth = e.httpStatus() != null && (e.httpStatus() == 401 || e.httpStatus() == 403);
        return error(auth ? HttpStatus.CONFLICT : HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> conflict(IllegalStateException e) {
        return error(HttpStatus.CONFLICT, e.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
