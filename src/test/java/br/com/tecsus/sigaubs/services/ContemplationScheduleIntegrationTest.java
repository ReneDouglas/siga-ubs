package br.com.tecsus.sigaubs.services;

import br.com.tecsus.sigaubs.entities.Appointment;
import br.com.tecsus.sigaubs.entities.BasicHealthUnit;
import br.com.tecsus.sigaubs.entities.MedicalProcedure;
import br.com.tecsus.sigaubs.entities.MedicalSlot;
import br.com.tecsus.sigaubs.entities.Patient;
import br.com.tecsus.sigaubs.entities.Specialty;
import br.com.tecsus.sigaubs.entities.Tenant;
import br.com.tecsus.sigaubs.enums.AppointmentStatus;
import br.com.tecsus.sigaubs.enums.Priorities;
import br.com.tecsus.sigaubs.enums.ProcedureType;
import br.com.tecsus.sigaubs.enums.Roles;
import br.com.tecsus.sigaubs.enums.SocialSituationRating;
import br.com.tecsus.sigaubs.repositories.AppointmentRepository;
import br.com.tecsus.sigaubs.repositories.AppointmentStatusHistoryRepository;
import br.com.tecsus.sigaubs.repositories.BasicHealthUnitRepository;
import br.com.tecsus.sigaubs.repositories.ContemplationJobExecutionRepository;
import br.com.tecsus.sigaubs.repositories.MedicalProcedureRepository;
import br.com.tecsus.sigaubs.repositories.MedicalSlotRepository;
import br.com.tecsus.sigaubs.repositories.PatientRepository;
import br.com.tecsus.sigaubs.repositories.SpecialtyRepository;
import br.com.tecsus.sigaubs.repositories.TenantRepository;
import br.com.tecsus.sigaubs.support.TestDataFactory;
import br.com.tecsus.sigaubs.tenancy.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Executa a rotina de contemplação de ponta a ponta contra o banco de teste.
 *
 * <p>Não é {@code @Transactional} de propósito: o Hibernate fixa o tenant ao abrir a sessão,
 * e a rotina precisa abrir uma transação por tenant, como em produção. Os dados ficam gravados,
 * e o tenant é desativado ao final para não entrar em outras execuções da rotina.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContemplationScheduleIntegrationTest {

    @Autowired private ContemplationScheduleService contemplationScheduleService;
    @Autowired private ContemplationService contemplationService;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private BasicHealthUnitRepository basicHealthUnitRepository;
    @Autowired private SpecialtyRepository specialtyRepository;
    @Autowired private MedicalProcedureRepository medicalProcedureRepository;
    @Autowired private PatientRepository patientRepository;
    @Autowired private AppointmentRepository appointmentRepository;
    @Autowired private AppointmentStatusHistoryRepository historyRepository;
    @Autowired private MedicalSlotRepository medicalSlotRepository;
    @Autowired private ContemplationJobExecutionRepository jobExecutionRepository;
    @Autowired private Clock clock;
    @Autowired private TransactionTemplate transactionTemplate;

    private Tenant tenant;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        if (tenant != null) {
            tenant.setStatus("DISABLED");
            tenantRepository.saveAndFlush(tenant);
        }
    }

    @Test
    void deveContemplarPorPrioridadeUsandoSomenteVagasDoMesCorrente() {
        tenant = tenant();
        YearMonth currentMonth = YearMonth.now(clock);
        LocalDateTime now = LocalDateTime.now(clock);

        var data = withTenant(() -> {
            BasicHealthUnit ubs = ubs();
            MedicalProcedure procedure = procedure(specialty());
            MedicalSlot currentSlot = slot(ubs, procedure, currentMonth, 2);
            MedicalSlot previousMonthSlot = slot(ubs, procedure, currentMonth.minusMonths(1), 5);
            Appointment longWaiting = appointment(patient(ubs), procedure, Priorities.ELETIVO, now.minusMonths(5));
            Appointment urgent = appointment(patient(ubs), procedure, Priorities.URGENCIA, now.minusDays(2));
            Appointment elective = appointment(patient(ubs), procedure, Priorities.ELETIVO, now.minusDays(1));
            return new Scenario(currentSlot, previousMonthSlot, longWaiting, urgent, elective);
        });

        contemplationScheduleService.executeContemplation();

        // Associações lazy: as verificações rodam numa transação aberta depois de definir o tenant.
        withTenant(() -> transactionTemplate.execute(status -> {
            assertContemplated(data.longWaiting(), Priorities.MAIS_DE_QUATRO_MESES, data.currentSlot());
            assertContemplated(data.urgent(), Priorities.URGENCIA, data.currentSlot());

            Appointment elective = appointmentRepository.findById(data.elective().getId()).orElseThrow();
            assertThat(elective.getStatus()).isEqualTo(AppointmentStatus.AGUARDANDO_CONTEMPLACAO);
            assertThat(elective.getContemplation()).isNull();

            assertThat(medicalSlotRepository.findById(data.currentSlot().getId()).orElseThrow().getCurrentSlots())
                    .isZero();
            assertThat(medicalSlotRepository.findById(data.previousMonthSlot().getId()).orElseThrow()
                    .getCurrentSlots()).isEqualTo(5);
            return null;
        }));

        assertThat(jobExecutionRepository.findFirstByTenantIdOrderByStartedAtDescIdDesc(tenant.getId()))
                .hasValueSatisfying(execution -> assertThat(execution.getStatus()).isEqualTo("COMPLETED"));
    }

    @Test
    void deveCancelarContemplacaoPersistindoStatusEDevolvendoAVagaUmaUnicaVez() {
        tenant = tenant();
        var data = withTenant(() -> {
            BasicHealthUnit ubs = ubs();
            MedicalProcedure procedure = procedure(specialty());
            MedicalSlot slot = slot(ubs, procedure, YearMonth.now(clock), 3);
            Appointment cancelled = appointment(patient(ubs), procedure, Priorities.ELETIVO, LocalDateTime.now(clock));
            Appointment kept = appointment(patient(ubs), procedure, Priorities.ELETIVO, LocalDateTime.now(clock));
            for (Appointment appointment : new Appointment[]{cancelled, kept}) {
                assertThat(contemplationService.contemplateAppointmentByJob(
                        appointment.getId(), slot.getId(), Priorities.DATA_DA_MARCACAO).sucesso()).isTrue();
            }
            Long contemplationId = appointmentRepository.findById(cancelled.getId()).orElseThrow()
                    .getContemplation().getId();
            return new CancelScenario(slot.getId(), cancelled.getId(), contemplationId);
        });
        var sms = TestDataFactory.userDetails("sms", "Gestor SMS", null, tenant.getId(), tenant.getSlug(),
                Roles.ROLE_SMS);

        var first = withTenant(() -> contemplationService.cancelContemplationByAdmin(
                data.contemplationId(), "Paciente desistiu", sms));
        var second = withTenant(() -> contemplationService.cancelContemplationByAdmin(
                data.contemplationId(), "Paciente desistiu", sms));

        assertThat(first.sucesso()).isTrue();
        assertThat(second.mensagem()).isEqualTo("A contemplação já foi cancelada.");
        withTenant(() -> {
            assertThat(appointmentRepository.findById(data.appointmentId()).orElseThrow().getStatus())
                    .isEqualTo(AppointmentStatus.CONTEMPLACAO_CANCELADA);
            assertThat(medicalSlotRepository.findById(data.slotId()).orElseThrow().getCurrentSlots()).isEqualTo(2);
            return null;
        });
    }

    private record CancelScenario(Long slotId, Long appointmentId, Long contemplationId) {
    }

    private void assertContemplated(Appointment original, Priorities criterion, MedicalSlot slot) {
        Appointment appointment = appointmentRepository.findById(original.getId()).orElseThrow();
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.PACIENTE_CONTEMPLADO);
        assertThat(appointment.getContemplation()).isNotNull();
        assertThat(appointment.getContemplation().getContemplatedBy()).isEqualTo(criterion);
        assertThat(appointment.getContemplation().getMedicalSlot().getId()).isEqualTo(slot.getId());
        assertThat(historyRepository.findAllByAppointment(appointment))
                .anyMatch(history -> history.getStatus() == AppointmentStatus.PACIENTE_CONTEMPLADO);
    }

    private record Scenario(MedicalSlot currentSlot, MedicalSlot previousMonthSlot,
            Appointment longWaiting, Appointment urgent, Appointment elective) {
    }

    private <T> T withTenant(Supplier<T> action) {
        TenantContextHolder.setTenant(tenant.getId(), tenant.getSlug());
        try {
            return action.get();
        } finally {
            TenantContextHolder.clear();
        }
    }

    private Tenant tenant() {
        String slug = "rotina-" + UUID.randomUUID().toString().substring(0, 8);
        Tenant created = new Tenant();
        created.setSlug(slug);
        created.setName("Tenant " + slug);
        created.setDomain(slug + ".sigaubs.com.br");
        created.setStatus("ACTIVE");
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return tenantRepository.saveAndFlush(created);
    }

    private BasicHealthUnit ubs() {
        BasicHealthUnit ubs = new BasicHealthUnit();
        ubs.setName("UBS Rotina");
        ubs.setNeighborhood("Centro");
        ubs.setCreationDate(LocalDateTime.now());
        ubs.setCreationUser("test");
        return basicHealthUnitRepository.saveAndFlush(ubs);
    }

    private Specialty specialty() {
        Specialty specialty = new Specialty();
        specialty.setTitle("Cardiologia");
        specialty.setDescription("Cardiologia");
        specialty.setActive(true);
        specialty.setCreationDate(LocalDateTime.now());
        specialty.setCreationUser("test");
        return specialtyRepository.saveAndFlush(specialty);
    }

    private MedicalProcedure procedure(Specialty specialty) {
        MedicalProcedure procedure = new MedicalProcedure();
        procedure.setDescription("Consulta");
        procedure.setProcedureType(ProcedureType.CONSULTA);
        procedure.setSpecialty(specialty);
        procedure.setCreationDate(LocalDateTime.now());
        procedure.setCreationUser("test");
        return medicalProcedureRepository.saveAndFlush(procedure);
    }

    private Patient patient(BasicHealthUnit ubs) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Patient patient = new Patient();
        patient.setName("Paciente " + suffix);
        patient.setSusNumber("sus-" + suffix);
        patient.setCpf("cpf-" + suffix);
        patient.setGender("Feminino");
        patient.setBirthDate(LocalDate.of(1990, 1, 1));
        patient.setSocialSituationRating(SocialSituationRating.UM_SALARIO_MINIMO);
        patient.setPhoneNumber("81999999999");
        patient.setAddressStreet("Rua Teste");
        patient.setAddressNumber("1");
        patient.setAcsName("ACS");
        patient.setBasicHealthUnit(ubs);
        patient.setCreationDate(LocalDateTime.now());
        patient.setCreationUser("test");
        return patientRepository.saveAndFlush(patient);
    }

    private Appointment appointment(Patient patient, MedicalProcedure procedure, Priorities priority,
            LocalDateTime requestDate) {
        Appointment appointment = new Appointment();
        appointment.setPatient(patient);
        appointment.setMedicalProcedure(procedure);
        appointment.setPriority(priority);
        appointment.setStatus(AppointmentStatus.AGUARDANDO_CONTEMPLACAO);
        appointment.setRequestDate(requestDate);
        appointment.setCreationUser("test");
        return appointmentRepository.saveAndFlush(appointment);
    }

    private MedicalSlot slot(BasicHealthUnit ubs, MedicalProcedure procedure, YearMonth referenceMonth,
            int currentSlots) {
        MedicalSlot slot = new MedicalSlot();
        slot.setBasicHealthUnit(ubs);
        slot.setMedicalProcedure(procedure);
        slot.setReferenceMonth(referenceMonth);
        slot.setTotalSlots(currentSlots);
        slot.setCurrentSlots(currentSlots);
        slot.setCreationDate(LocalDateTime.now());
        slot.setCreationUser("test");
        return medicalSlotRepository.saveAndFlush(slot);
    }
}
