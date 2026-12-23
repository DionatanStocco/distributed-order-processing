package dev.distributedorders.order;

import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Component
class DemoScenarios {
    private static final List<String> ALLOWED = List.of("DECLINE", "TRANSIENT_ONCE");
    private final boolean enabled;

    DemoScenarios(Environment environment) {
        enabled = environment.acceptsProfiles(Profiles.of("demo"));
    }

    List<String> available() { return enabled ? ALLOWED : List.of(); }

    String validate(String scenario) {
        if (scenario == null) return null;
        if (!enabled) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Demo scenarios are disabled");
        if (!ALLOWED.contains(scenario)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown demo scenario");
        return scenario;
    }
}

@RestController
class DemoCapabilitiesController {
    private final DemoScenarios demo;
    DemoCapabilitiesController(DemoScenarios demo) { this.demo = demo; }

    @GetMapping("/orders/capabilities")
    Capabilities capabilities() { return new Capabilities(demo.available()); }

    record Capabilities(List<String> paymentScenarios) {}
}
