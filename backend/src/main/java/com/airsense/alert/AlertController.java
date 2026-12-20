package com.airsense.alert;

import com.airsense.alert.AlertModels.AlertPage;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/devices")
public class AlertController {
  private final AlertService service;

  public AlertController(AlertService service) {
    this.service = service;
  }

  @GetMapping("/{id}/alerts")
  public AlertPage alerts(
      @PathVariable String id,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String from,
      @RequestParam(required = false) String to,
      @RequestParam(defaultValue = "50") int limit,
      @RequestParam(required = false) String cursor) {
    return service.page(id, status, from, to, limit, cursor);
  }
}
