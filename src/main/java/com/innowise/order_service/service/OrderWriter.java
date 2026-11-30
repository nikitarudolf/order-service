package com.innowise.order_service.service;

import com.innowise.order_service.dto.OrderItemRequest;
import com.innowise.order_service.dto.OrderResponse;
import com.innowise.order_service.dto.UserInfo;
import com.innowise.order_service.entity.Item;
import com.innowise.order_service.entity.Order;
import com.innowise.order_service.entity.OrderItem;
import com.innowise.order_service.exception.ItemNotFoundException;
import com.innowise.order_service.exception.OrderValidationException;
import com.innowise.order_service.mapper.OrderMapper;
import com.innowise.order_service.repository.ItemRepository;
import com.innowise.order_service.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
public class OrderWriter {

    private static final BigDecimal TOTAL_PRICE_LIMIT = new BigDecimal("10000000000");

    private final OrderRepository orderRepository;
    private final ItemRepository itemRepository;
    private final OrderMapper orderMapper;

    @Transactional
    public OrderResponse create(UserInfo user, List<OrderItemRequest> items) {
        Order order = new Order(user.id(), orderMapper.toSnapshot(user));
        setItems(order, items);
        return orderMapper.toResponse(orderRepository.saveAndFlush(order));
    }

    void setItems(Order order, List<OrderItemRequest> requests) {
        Map<Long, Item> itemsById = loadCatalogItems(requests.stream().map(OrderItemRequest::itemId).toList());
        List<OrderItem> items = requests.stream()
                .map(request -> orderMapper.toEntity(request, requireItem(itemsById, request.itemId())))
                .toList();

        BigDecimal total = calculateTotal(items, OrderItem::getUnitPrice);
        order.updateItems(items);
        order.setTotalPrice(total);
    }

    void refreshPrices(Order order) {
        List<OrderItem> items = order.getItems();
        Map<Long, Item> itemsById = loadCatalogItems(items.stream().map(line -> line.getItem().getId()).toList());
        Function<OrderItem, BigDecimal> catalogPrice = line -> requireItem(itemsById, line.getItem().getId()).getPrice();
        BigDecimal total = calculateTotal(items, catalogPrice);
        items.forEach(line -> line.setUnitPrice(catalogPrice.apply(line)));
        order.setTotalPrice(total);
    }

    private Map<Long, Item> loadCatalogItems(List<Long> itemIds) {
        Map<Long, Item> itemsById = new HashMap<>();
        for (Item item : itemRepository.findAllById(itemIds.stream().distinct().toList())) {
            itemsById.put(item.getId(), item);
        }
        return itemsById;
    }

    private Item requireItem(Map<Long, Item> itemsById, Long itemId) {
        Item item = itemsById.get(itemId);
        if (item == null) {
            throw new ItemNotFoundException(itemId);
        }
        return item;
    }

    private BigDecimal calculateTotal(List<OrderItem> items, Function<OrderItem, BigDecimal> unitPrice) {
        BigDecimal total = items.stream()
                .map(line -> unitPrice.apply(line).multiply(BigDecimal.valueOf(line.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(TOTAL_PRICE_LIMIT) >= 0) {
            throw new OrderValidationException("Order total is too large");
        }
        return total;
    }
}
