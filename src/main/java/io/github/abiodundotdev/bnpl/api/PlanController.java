package io.github.abiodundotdev.bnpl.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/plans")
public class PlanController {
    private final PlanService service;

    public PlanController(PlanService service) { this.service = service; }

    /** Called by the merchant's checkout. Idempotency-Key makes a retried checkout safe. */
    @PostMapping
    public ResponseEntity<Dtos.PlanView> create(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Dtos.CreatePlan body) {
        var result = service.create(key, body);
        var view = result.plan();
        return result.replayed() ? ResponseEntity.ok(view) : ResponseEntity.created(URI.create("/plans/" + view.id())).body(view);
    }

    @GetMapping("/{id}")
    public Dtos.PlanView get(@PathVariable UUID id) { return service.get(id); }

    @PostMapping("/{id}/payments")
    public Dtos.PlanView pay(@PathVariable UUID id, @Valid @RequestBody Dtos.MoneyRequest body) {
        return service.pay(id, body.amount());
    }

    @PostMapping("/{id}/refunds")
    public Dtos.PlanView refund(@PathVariable UUID id, @Valid @RequestBody Dtos.MoneyRequest body) {
        return service.refund(id, body.amount());
    }
}
