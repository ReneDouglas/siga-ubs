package br.com.tecsus.sigaubs.services;

import br.com.tecsus.sigaubs.dtos.EntityIdDTO;
import br.com.tecsus.sigaubs.dtos.MedicalSlotBatchCommandDTO;
import br.com.tecsus.sigaubs.dtos.MedicalSlotCommandDTO;
import br.com.tecsus.sigaubs.entities.MedicalSlot;
import br.com.tecsus.sigaubs.enums.ProcedureType;
import br.com.tecsus.sigaubs.enums.Roles;
import br.com.tecsus.sigaubs.repositories.BasicHealthUnitRepository;
import br.com.tecsus.sigaubs.repositories.MedicalProcedureRepository;
import br.com.tecsus.sigaubs.repositories.MedicalSlotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static br.com.tecsus.sigaubs.support.TestDataFactory.procedure;
import static br.com.tecsus.sigaubs.support.TestDataFactory.slot;
import static br.com.tecsus.sigaubs.support.TestDataFactory.specialty;
import static br.com.tecsus.sigaubs.support.TestDataFactory.ubs;
import static br.com.tecsus.sigaubs.support.TestDataFactory.userDetails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MedicalSlotServiceTest {

    @Mock
    private MedicalSlotRepository medicalSlotRepository;

    @Mock
    private BasicHealthUnitRepository basicHealthUnitRepository;

    @Mock
    private MedicalProcedureRepository medicalProcedureRepository;

    // 31/07/2026 22:30 em São Paulo = 01/08/2026 01:30 em UTC: dia e mês diferem entre os fusos.
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-01T01:30:00Z"), ZoneId.of("America/Sao_Paulo"));

    private MedicalSlotService medicalSlotService;

    @BeforeEach
    void setUp() {
        medicalSlotService = new MedicalSlotService(
                medicalSlotRepository, basicHealthUnitRepository, medicalProcedureRepository, CLOCK);
    }

    @Test
    void deveRegistrarLoteDeVagasParaMesmaUbs() {
        var ubs = ubs(1L, "UBS");
        var procedure = procedure(10L, "Consulta", ProcedureType.CONSULTA, specialty(1L, "Cardiologia"));
        when(basicHealthUnitRepository.findById(1L)).thenReturn(Optional.of(ubs));
        when(medicalProcedureRepository.findById(10L)).thenReturn(Optional.of(procedure));
        MedicalSlotBatchCommandDTO form = new MedicalSlotBatchCommandDTO();
        form.setAvailableMedicalSlots(List.of(row(1L, 10L, 5), row(1L, 10L, 3)));

        var resultado = medicalSlotService.registerAvailableMedicalSlotsBatch(
                form,
                userDetails("admin", "Admin", null, 1L, "afogados", Roles.ROLE_SMS));

        assertThat(resultado.sucesso()).isTrue();
        ArgumentCaptor<List<MedicalSlot>> captor = ArgumentCaptor.forClass(List.class);
        verify(medicalSlotRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(MedicalSlot::getCurrentSlots).containsExactly(5, 3);
        assertThat(captor.getValue()).extracting(MedicalSlot::getCreationUser).containsExactly("Admin", "Admin");
        assertThat(captor.getValue()).allMatch(slot -> slot.getCreationDate() != null);
    }

    @Test
    void deveBloquearLoteComUbsDistintas() {
        MedicalSlotBatchCommandDTO form = new MedicalSlotBatchCommandDTO();
        form.setAvailableMedicalSlots(List.of(row(1L, 10L, 5), row(2L, 10L, 3)));

        var resultado = medicalSlotService.registerAvailableMedicalSlotsBatch(
                form,
                userDetails("admin", "Admin", null, 1L, "afogados", Roles.ROLE_SMS));

        assertThat(resultado.falhou()).isTrue();
        assertThat(resultado.mensagem()).contains("UBS");

        verify(medicalSlotRepository, never()).saveAll(any());
    }

    @Test
    void deveAdicionarRemoverVagaERespeitarLimites() {
        var stored = slot(1L, ubs(1L, "UBS"), null, 5, 4);
        when(medicalSlotRepository.incrementIfBelowTotal(1L)).thenAnswer(invocation -> {
            if (stored.getCurrentSlots() >= stored.getTotalSlots()) {
                return 0;
            }
            stored.setCurrentSlots(stored.getCurrentSlots() + 1);
            return 1;
        });
        when(medicalSlotRepository.decrementIfAvailable(1L)).thenAnswer(invocation -> {
            if (stored.getCurrentSlots() <= 0) {
                return 0;
            }
            stored.setCurrentSlots(stored.getCurrentSlots() - 1);
            return 1;
        });
        when(medicalSlotRepository.findById(1L)).thenReturn(Optional.of(stored));

        var addResult = medicalSlotService.addSlot(stored);
        assertThat(addResult.sucesso()).isTrue();
        assertThat(addResult.valor().getCurrentSlots()).isEqualTo(5);

        var addFailure = medicalSlotService.addSlot(stored);
        assertThat(addFailure.falhou()).isTrue();
        assertThat(addFailure.mensagem()).contains("limite máximo");

        stored.setCurrentSlots(1);
        var removeResult = medicalSlotService.removeSlot(stored);
        assertThat(removeResult.sucesso()).isTrue();
        assertThat(removeResult.valor().getCurrentSlots()).isZero();

        var removeFailure = medicalSlotService.removeSlot(stored);
        assertThat(removeFailure.falhou()).isTrue();
        assertThat(removeFailure.mensagem()).contains("Não há mais slots");
    }

    @Test
    void deveBuscarVagasDisponiveisSomenteNoMesCorrente() {
        medicalSlotService.findCurrentMonthAvailableSlots(10L, 1L);
        medicalSlotService.findAvailableSlotsByReferenceMonth();

        verify(medicalSlotRepository).findAvailableSlotsByMedicalProcedureAndUBS(
                10L, 1L, YearMonth.of(2026, 7), YearMonth.of(2026, 8));
        verify(medicalSlotRepository).findAllAvailableSlotsByReferenceMonth(
                YearMonth.of(2026, 7), YearMonth.of(2026, 8));
    }

    @Test
    void deveAceitarParaContemplacaoSomenteVagaDoMesCorrente() {
        var julho = slot(1L, ubs(1L, "UBS"), null, 5, 3);
        julho.setReferenceMonth(YearMonth.of(2026, 7));
        var agosto = slot(2L, ubs(1L, "UBS"), null, 5, 3);
        agosto.setReferenceMonth(YearMonth.of(2026, 8));
        when(medicalSlotRepository.findById(1L)).thenReturn(Optional.of(julho));
        when(medicalSlotRepository.findById(2L)).thenReturn(Optional.of(agosto));

        assertThat(medicalSlotService.findCurrentMonthSlot(1L)).isSameAs(julho);
        assertThat(medicalSlotService.findCurrentMonthSlot(2L)).isNull();
    }

    private MedicalSlotCommandDTO row(Long ubsId, Long procedureId, int totalSlots) {
        MedicalSlotCommandDTO row = new MedicalSlotCommandDTO();
        row.setBasicHealthUnit(new EntityIdDTO(ubsId));
        row.setMedicalProcedure(new EntityIdDTO(procedureId));
        row.setTotalSlots(totalSlots);
        row.setReferenceMonth(YearMonth.now());
        return row;
    }
}
