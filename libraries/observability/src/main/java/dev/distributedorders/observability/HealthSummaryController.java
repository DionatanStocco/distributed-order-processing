package dev.distributedorders.observability;

import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class HealthSummaryController {
    private final HealthEndpoint health;

    HealthSummaryController(HealthEndpoint health) { this.health = health; }

    @GetMapping("/operations/health")
    ResponseEntity<Summary> summary() {
        String status = health.health().getStatus().getCode();
        String safe = switch (status) {
            case "UP", "DOWN", "OUT_OF_SERVICE" -> status;
            default -> "UNKNOWN";
        };
        return ResponseEntity.status("UP".equals(safe) ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(new Summary(safe));
    }

    record Summary(String status) {}
}
