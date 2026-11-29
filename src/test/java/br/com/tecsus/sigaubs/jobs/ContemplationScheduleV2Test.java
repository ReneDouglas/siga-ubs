package br.com.tecsus.sigaubs.jobs;

import br.com.tecsus.sigaubs.services.ContemplationScheduleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(OutputCaptureExtension.class)
class ContemplationScheduleV2Test {

    private final ContemplationScheduleService service = mock(ContemplationScheduleService.class);
    private final ContemplationScheduleV2 job = new ContemplationScheduleV2(service, Duration.ofMillis(1));

    @Test
    void deveTentarQuatroVezesERegistrarFalhaFinalSemPropagarExcecao(CapturedOutput output) {
        doThrow(new RuntimeException("banco indisponível")).when(service).executeContemplation();

        job.processContemplationTask();

        verify(service, times(4)).executeContemplation();
        assertThat(output)
                .contains("Tentativa 2 de 4", "Tentativa 3 de 4", "Tentativa 4 de 4")
                .contains("Número de tentativas: 4", "Erro: banco indisponível")
                .doesNotContain("Tentativa 1 de 4", "Tentativa 5 de 4");
    }

    @Test
    void devePararDeTentarQuandoARotinaVoltaAFuncionar(CapturedOutput output) {
        doThrow(new RuntimeException("falha temporária")).doNothing().when(service).executeContemplation();

        job.processContemplationTask();

        verify(service, times(2)).executeContemplation();
        assertThat(output)
                .contains("Tentativa 2 de 4", "Mensagem de erro: falha temporária")
                .doesNotContain("Tentativa 3 de 4", "Todas as tentativas");
    }
}
