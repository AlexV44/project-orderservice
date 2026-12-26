package com.project.order_service.kafka.listener;

import com.project.order_service.kafka.event.PaymentEvent;
import com.project.order_service.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventListener {

    private final OrderService orderService;

    @KafkaListener(topics = "${app.kafka.topics.payment-events}")
    public void onPaymentEvent(PaymentEvent event) {
        log.info("Payment event received: order = {}, status = {}", event.orderId(), event.status());
        orderService.confirmPaymentResult(event.orderId(), event.status());
    }
}
