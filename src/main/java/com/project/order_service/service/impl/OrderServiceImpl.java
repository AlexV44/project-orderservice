package com.project.order_service.service.impl;

import com.project.order_service.client.UserClient;
import com.project.order_service.dto.request.OrderCreateRequest;
import com.project.order_service.dto.request.OrderUpdateRequest;
import com.project.order_service.dto.response.OrderDetailedResponse;
import com.project.order_service.entity.Item;
import com.project.order_service.entity.Order;
import com.project.order_service.entity.enums.OrderStatus;
import com.project.order_service.exception.notfound.ItemNotFoundException;
import com.project.order_service.exception.notfound.OrderNotFoundException;
import com.project.order_service.kafka.enums.PaymentStatus;
import com.project.order_service.repository.ItemRepository;
import com.project.order_service.repository.OrderRepository;
import com.project.order_service.repository.specification.OrderSpecification;
import com.project.order_service.service.OrderService;
import com.project.order_service.service.mapper.OrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final ItemRepository itemRepository;
    private final OrderMapper orderMapper;
    private final UserClient userClient;

    @Override
    public OrderDetailedResponse getOrderById(UUID id) {
        var order = findOrderOrThrow(id);
        var userResponse = userClient.getUserById(order.getUserId());
        return orderMapper.toDetailedDto(order, userResponse);
    }

    @Override
    @Transactional
    public OrderDetailedResponse createOrder(OrderCreateRequest request) {
        Map<UUID, Item> itemsById = itemRepository.findAllById(
                        request.items().stream().map(item -> item.itemId()).toList()
                ).stream()
                .collect(Collectors.toMap(Item::getId, Function.identity()));

        BigDecimal totalPrice = request.items().stream()
                .map(requestItem -> {
                    Item item = itemsById.get(requestItem.itemId());
                    if (item == null) {
                        throw new ItemNotFoundException(requestItem.itemId());
                    }
                    return item.getPrice().multiply(BigDecimal.valueOf(requestItem.quantity()));
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        var order = orderMapper.toEntity(request);

        if (order.getItems() != null) {
            order.getItems().forEach(orderItem -> {
                orderItem.setItem(itemsById.get(orderItem.getItem().getId()));
                orderItem.setOrder(order);
            });
        }

        order.setTotalPrice(totalPrice);
        order.setStatus(OrderStatus.PENDING);

        var savedOrder = orderRepository.save(order);

        var userResponse = userClient.getUserById(order.getUserId());

        return orderMapper.toDetailedDto(savedOrder, userResponse);
    }

    @Override
    public List<OrderDetailedResponse> getOrdersByUserEmail(String email) {
        var user = userClient.getUserByEmail(email);
        return orderRepository.getByUserId(user.id()).stream()
                .map(order -> orderMapper.toDetailedDto(order, user))
                .toList();
    }

    @Override
    public Page<OrderDetailedResponse> getFilteredOrders(List<OrderStatus> statuses, LocalDateTime startDate, LocalDateTime endDate, Pageable pageable) {
        var spec = Specification.where(OrderSpecification.hasStatus(statuses).and(OrderSpecification.createdBetween(startDate, endDate)));
        Page<Order> ordersPage = orderRepository.findAll(spec, pageable);

        return ordersPage.map(order -> {
            var userResponse = userClient.getUserById(order.getUserId());
            return orderMapper.toDetailedDto(order, userResponse);
        });
    }

    @Override
    public List<OrderDetailedResponse> getOrdersByUserId(UUID userId) {
        List<Order> orders = orderRepository.getByUserId(userId);
        if (orders.isEmpty()) {
            return List.of();
        }
        var userResponse = userClient.getUserById(userId);
        return orders.stream()
                .map(order -> orderMapper.toDetailedDto(order, userResponse))
                .toList();
    }

    @Override
    @Transactional
    public OrderDetailedResponse updateOrderById(UUID id, OrderUpdateRequest request) {
        var order = findOrderOrThrow(id);
        orderMapper.updateOrderFromDto(request, order);
        var userResponse = userClient.getUserById(order.getUserId());
        return orderMapper.toDetailedDto(order, userResponse);
    }

    @Override
    @Transactional
    public void confirmPaymentResult(UUID orderId, PaymentStatus status) {
        orderRepository.findById(orderId).ifPresentOrElse(order -> {
            if(order.getStatus() != OrderStatus.PENDING) {
                log.info("Order {} already {}, event ignored", orderId, order.getStatus());
                return;
            }
            order.setStatus(status == PaymentStatus.SUCCESS ? OrderStatus.PAID : OrderStatus.CANCELLED);
        }, () -> log.info("Order not found, id: {}", orderId));
    }

    @Override
    @Transactional
    public void softDeleteOrderById(UUID id) {
        var order = findOrderOrThrow(id);
        order.setDeleted(true);
    }

    @Override
    @Transactional
    public void deleteOrderById(UUID id) {
        orderRepository.deleteById(id);
    }

    private Order findOrderOrThrow(UUID id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new OrderNotFoundException(id));
    }
}
