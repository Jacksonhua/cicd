package com.local.cicd.build;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, Long> {

    boolean existsByProjectIdAndDeliveryId(Long projectId, String deliveryId);
}
