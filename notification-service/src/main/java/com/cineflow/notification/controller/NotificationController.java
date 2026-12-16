package com.cineflow.notification.controller;

import com.cineflow.notification.dto.NotificationRecord;
import com.cineflow.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    @GetMapping
    public List<NotificationRecord> listNotifications(
            @RequestParam(required = false) UUID bookingId,
            @RequestParam(required = false) Long userId
    ) {
        return notificationService.getNotifications(bookingId, userId);
    }
}
