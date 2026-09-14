package com.siva.commerceflow.payment;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class SimulatedPaymentService {
    public enum Outcome { SUCCESS, FAILURE }
    private final JdbcClient jdbc;
    public SimulatedPaymentService(JdbcClient jdbc) { this.jdbc = jdbc; }
    // A deterministic local database operation: no network, card details or external side effects.
    public boolean pay(UUID orderId, BigDecimal total, Outcome outcome) {
        UUID paymentId = UUID.randomUUID();
        String status = outcome == Outcome.SUCCESS ? "SUCCEEDED" : "FAILED";
        jdbc.sql("insert into payments(id,order_id,status,amount) values (?,?,?,?)")
                .params(paymentId, orderId, status, total).update();
        jdbc.sql("insert into payment_history(payment_id,status) values (?,?)").params(paymentId, status).update();
        return outcome == Outcome.SUCCESS;
    }
    public void refund(UUID orderId) {
        UUID paymentId = jdbc.sql("update payments set status='REFUNDED' where order_id=? and status='SUCCEEDED' returning id")
                .param(orderId).query(UUID.class).single();
        jdbc.sql("insert into payment_history(payment_id,status) values (?,'REFUNDED')").param(paymentId).update();
    }
}
