package br.com.tecsus.sigaubs.controllers;

import br.com.tecsus.sigaubs.jobs.ContemplationScheduleV2;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("dev")
public class ScheduleController {

    private final ContemplationScheduleV2 contemplationSchedule;

    public ScheduleController(ContemplationScheduleV2 contemplationSchedule) {
        this.contemplationSchedule = contemplationSchedule;
    }

    // No host admin: é o único lugar onde o admin global autentica.
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/admin/contemplation-management/test/schedule")
    public ResponseEntity<String> start() {
        contemplationSchedule.processContemplationTask();
        return ResponseEntity.ok("executado");
    }
}
