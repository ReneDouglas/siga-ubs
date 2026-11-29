package br.com.tecsus.sigaubs.jobs;

import br.com.tecsus.sigaubs.services.ContemplationScheduleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryState;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class ContemplationScheduleV2 {

    private static final Logger log = LoggerFactory.getLogger(ContemplationScheduleV2.class);

    private static final int MAX_RETRIES = 3;
    private static final int MAX_ATTEMPTS = MAX_RETRIES + 1;

    private final ContemplationScheduleService contemplationScheduleService;
    private final RetryTemplate retryTemplate;

    public ContemplationScheduleV2(
            ContemplationScheduleService contemplationScheduleService,
            @Value("${schedule.contemplation.retry-delay:5s}") Duration retryDelay) {
        this.contemplationScheduleService = contemplationScheduleService;
        this.retryTemplate = new RetryTemplate(RetryPolicy.builder()
                .includes(RuntimeException.class)
                .maxRetries(MAX_RETRIES)
                .delay(retryDelay)
                .build());
        this.retryTemplate.setRetryListener(new RetryListener() {
            @Override
            public void beforeRetry(RetryPolicy policy, Retryable<?> retryable, RetryState state) {
                log.warn("[retry] A rotina de contemplação falhou.");
                log.warn("[retry] Mensagem de erro: {}", state.getLastException().getMessage());
                log.warn("[retry] Tentativa {} de {}", state.getRetryCount() + 1, MAX_ATTEMPTS);
            }
        });
    }

    @Scheduled(cron = "${schedule.cron.contemplation}", zone = "${schedule.cron.contemplation.zone}")
    public void processContemplationTask() {
        try {
            retryTemplate.execute(() -> {
                log.info(" ");
                log.info("========================================");
                log.info("=== INICIANDO ROTINA DE CONTEMPLAÇÃO ===");
                log.info("========================================");
                log.info(" ");

                contemplationScheduleService.executeContemplation();
                return null;
            });
        } catch (RetryException e) {
            log.error("[retry] Todas as tentativas da rotina de contemplação falharam.");
            log.error("[retry] Número de tentativas: {}", e.getRetryCount() + 1);
            log.error("[retry] Erro: {}", e.getLastException().getMessage());
            log.error("[retry] Finalizando rotina de contemplação.");
        }
    }
}
