package br.com.tecsus.sigaubs.controllers;

import br.com.tecsus.sigaubs.dtos.PatientOpenAppointmentDTO;
import br.com.tecsus.sigaubs.entities.*;
import br.com.tecsus.sigaubs.enums.ProcedureType;
import br.com.tecsus.sigaubs.security.ActorContext;
import br.com.tecsus.sigaubs.security.SystemUserDetails;
import br.com.tecsus.sigaubs.security.ReauthenticationService;
import br.com.tecsus.sigaubs.services.*;
import br.com.tecsus.sigaubs.utils.PaginationPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Optional;
import jakarta.servlet.http.HttpSession;

@Controller
public class QueueController {

    private static final Logger log = LoggerFactory.getLogger(QueueController.class);

    private final AppointmentService appointmentService;
    private final MedicalSlotService medicalSlotService;
    private final BasicHealthUnitService basicHealthUnitService;
    private final SpecialtyService specialtyService;
    private final ContemplationService contemplationService;
    private final ReauthenticationService reauthenticationService;

    public QueueController(BasicHealthUnitService basicHealthUnitService, SpecialtyService specialtyService,
            AppointmentService appointmentService, MedicalSlotService medicalSlotService,
            ContemplationService contemplationService,
            ReauthenticationService reauthenticationService) {
        this.basicHealthUnitService = basicHealthUnitService;
        this.specialtyService = specialtyService;
        this.appointmentService = appointmentService;
        this.medicalSlotService = medicalSlotService;
        this.contemplationService = contemplationService;
        this.reauthenticationService = reauthenticationService;
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/queue-management")
    public String getQueuePage(Model model) {

        addFilterOptions(model);
        model.addAttribute("consultasPage",
                new PageImpl<PatientOpenAppointmentDTO>(
                        List.of(),
                        PaginationPolicy.defaultPageRequest(),
                        0));
        model.addAttribute("examesPage",
                new PageImpl<PatientOpenAppointmentDTO>(
                        List.of(),
                        PaginationPolicy.defaultPageRequest(),
                        0));
        model.addAttribute("cirurgiasPage",
                new PageImpl<PatientOpenAppointmentDTO>(
                        List.of(),
                        PaginationPolicy.defaultPageRequest(),
                        0));
        model.addAttribute("hide", "hidden");

        return "queueManagement/queue_management";
    }

    // Sem @PreAuthorize de propósito: a fila v2 fica visível para qualquer usuário autenticado
    // (ATENDENTE, ENFERMEIRO, ACS, USER), não só ADMIN/SMS. Contemplar continua restrito
    // (/queue-management/v2/contemplate exige ADMIN/SMS).
    // Pontos de atenção desta decisão (valem também para /v2/search e /v2/paginated):
    //  - A fila exibe o nome do paciente (dado pessoal, LGPD) para todos esses perfis.
    //  - Para quem não é ADMIN/SMS, o filtro de UBS é forçado para a UBS do usuário logado.
    //    Se o usuário não tiver UBS vinculada (getBasicHealthUnitId() == null), o filtro vira null
    //    e a consulta devolve a fila de TODAS as UBS do tenant.
    @GetMapping("/queue-management/v2")
    public String getQueuePageV2(Model model,
            @RequestParam(required = false) Long basicHealthUnit,
            @RequestParam(required = false) Long specialty,
            @RequestParam(required = false) Long medicalProcedure,
            @RequestParam(required = false) String procedureType,
            @AuthenticationPrincipal SystemUserDetails loggedUser) {

        boolean isAdminOrSms = ActorContext.from(loggedUser)
                .canAccessAllBasicHealthUnits();

        if (!isAdminOrSms) {
            basicHealthUnit = loggedUser.getBasicHealthUnitId();
            model.addAttribute("basicHealthUnits",
                    basicHealthUnit != null
                            ? List.of(basicHealthUnitService.findSystemUserUBS(basicHealthUnit))
                            : List.of());
        } else {
            model.addAttribute("basicHealthUnits", basicHealthUnitService.findAllUBS());
        }

        model.addAttribute("specialties", specialtyService.findSpecialties());

        var queuePage = appointmentService
                .findOpenAppointmentsQueuePaginatedV2(
                        basicHealthUnit,
                        specialty,
                        medicalProcedure,
                        PaginationPolicy.defaultPageRequest());

        model.addAttribute("queuePage", queuePage);
        model.addAttribute("selectedUBS", basicHealthUnit);
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMedicalProcedure", medicalProcedure);
        model.addAttribute("selectedProcedureType", procedureType);
        model.addAttribute("procedures", List.of());

        return "queueManagement/queue_management_v2";

    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/queue-management/search")
    public String searchOpenAppointmentsQueue(@RequestParam Long basicHealthUnit,
            @RequestParam Long specialty,
            Model model) {

        var consultas = appointmentService
                .findOpenAppointmentsQueuePaginated(
                        ProcedureType.CONSULTA,
                        basicHealthUnit,
                        specialty,
                        PaginationPolicy.defaultPageRequest());
        var exames = appointmentService
                .findOpenAppointmentsQueuePaginated(
                        ProcedureType.EXAME,
                        basicHealthUnit,
                        specialty,
                        PaginationPolicy.defaultPageRequest());
        var cirurgias = appointmentService
                .findOpenAppointmentsQueuePaginated(
                        ProcedureType.CIRURGIA,
                        basicHealthUnit,
                        specialty,
                        PaginationPolicy.defaultPageRequest());

        var totalProceduresType = appointmentService.findProcedureTypeTotal(basicHealthUnit, specialty);
        var totalMedicalProcedures = appointmentService.findMedicalProceduresTotal(basicHealthUnit, specialty);

        model.addAttribute("selectedUBS", basicHealthUnit);
        model.addAttribute("basicHealthUnits", basicHealthUnitService.findAllUBS());
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("specialties", specialtyService.findSpecialties());
        model.addAttribute("consultasPage", consultas);
        model.addAttribute("examesPage", exames);
        model.addAttribute("cirurgiasPage", cirurgias);
        model.addAttribute("totalProceduresType", totalProceduresType);
        model.addAttribute("totalMedicalProcedures", totalMedicalProcedures);
        model.addAttribute("hide", "hidden");

        return "queueManagement/queue_management";
    }

    // Sem @PreAuthorize de propósito: ver comentário em getQueuePageV2.
    @GetMapping("/queue-management/v2/search")
    public String searchOpenAppointmentsQueueV2(@RequestParam(required = false) Long basicHealthUnit,
            @RequestParam(required = false) Long specialty,
            @RequestParam(required = false) Long medicalProcedure,
            @RequestParam(required = false) String procedureType,
            Model model,
            @AuthenticationPrincipal SystemUserDetails loggedUser) {

        boolean isAdminOrSms = ActorContext.from(loggedUser)
                .canAccessAllBasicHealthUnits();

        if (!isAdminOrSms) {
            basicHealthUnit = loggedUser.getBasicHealthUnitId();
        }

        var queuePage = appointmentService
                .findOpenAppointmentsQueuePaginatedV2(
                        basicHealthUnit,
                        specialty,
                        medicalProcedure,
                        PaginationPolicy.defaultPageRequest());

        model.addAttribute("selectedUBS", basicHealthUnit);
        model.addAttribute("basicHealthUnits", basicHealthUnitService.findAllUBS());
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMedicalProcedure", medicalProcedure);
        model.addAttribute("selectedProcedureType", procedureType);
        model.addAttribute("specialties", specialtyService.findSpecialties());
        model.addAttribute("queuePage", queuePage);

        return "queueManagement/queueFragments/queue_datatable";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/queue-management/paginated")
    public String getOpenAppointmentsQueuePaginated(Model model,
            @RequestParam(value = "page", defaultValue = "0", required = false) int currentPage,
            @RequestParam(value = "consultasPageSize", defaultValue = ""
                    + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int consultasPageSize,
            @RequestParam(value = "examesPageSize", defaultValue = ""
                    + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int examesPageSize,
            @RequestParam(value = "cirurgiasPageSize", defaultValue = ""
                    + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int cirurgiasPageSize,
            @RequestParam(value = "ubs") Long ubs,
            @RequestParam(value = "specialty") Long specialty,
            @RequestParam(value = "type") String procedureType) {

        model.addAttribute("selectedUBS", ubs);
        model.addAttribute("selectedSpecialty", specialty);

        if (procedureType.equals(ProcedureType.CONSULTA.toString())) {
            model.addAttribute("consultasPage", appointmentService
                    .findOpenAppointmentsQueuePaginated(
                            ProcedureType.CONSULTA,
                            ubs,
                            specialty,
                            PaginationPolicy.pageRequest(currentPage, consultasPageSize)));
            return "queueManagement/queueFragments/queue_tabs_consultas";
        } else if (procedureType.equals(ProcedureType.EXAME.toString())) {
            model.addAttribute("examesPage", appointmentService
                    .findOpenAppointmentsQueuePaginated(
                            ProcedureType.EXAME,
                            ubs,
                            specialty,
                            PaginationPolicy.pageRequest(currentPage, examesPageSize)));
            return "queueManagement/queueFragments/queue_tabs_exames";
        } else if (procedureType.equals(ProcedureType.CIRURGIA.toString())) {
            model.addAttribute("cirurgiasPage", appointmentService
                    .findOpenAppointmentsQueuePaginated(
                            ProcedureType.CIRURGIA,
                            ubs,
                            specialty,
                            PaginationPolicy.pageRequest(currentPage, cirurgiasPageSize)));
            return "queueManagement/queueFragments/queue_tabs_cirurgias";

        }
        return "queueManagement/queue_management";
    }

    // Sem @PreAuthorize de propósito: ver comentário em getQueuePageV2.
    @GetMapping("/queue-management/v2/paginated")
    public String getOpenAppointmentsQueuePaginatedV2(Model model,
            @RequestParam(value = "page", defaultValue = "0", required = false) int page,
            @RequestParam(value = "size", defaultValue = ""
                    + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int size,
            @RequestParam(value = "ubs", required = false) Long ubs,
            @RequestParam(value = "specialty", required = false) Long specialty,
            @RequestParam(value = "medicalProcedure", required = false) Long medicalProcedure,
            @RequestParam(value = "procedureType", required = false) String procedureType,
            @AuthenticationPrincipal SystemUserDetails loggedUser) {

        boolean isAdminOrSms = ActorContext.from(loggedUser)
                .canAccessAllBasicHealthUnits();

        if (!isAdminOrSms) {
            ubs = loggedUser.getBasicHealthUnitId();
        }

        model.addAttribute("selectedUBS", ubs);
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMedicalProcedure", medicalProcedure);
        model.addAttribute("selectedProcedureType", procedureType);

        model.addAttribute("queuePage", appointmentService
                .findOpenAppointmentsQueuePaginatedV2(
                        ubs,
                        specialty,
                        medicalProcedure,
                        PaginationPolicy.pageRequest(page, size)));

        return "queueManagement/queueFragments/queue_datatable";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/queue-management/{id}/load")
    public String loadOpenAppointment(@PathVariable Long id,
            @RequestParam Long ubs,
            @RequestParam Long specialty,
            Model model) {

        var appointmentResult = appointmentService.findByIdWithQueueDetails(id);
        if (appointmentResult.falhou()) {
            model.addAttribute("message", appointmentResult.mensagem());
            return "queueManagement/queueFragments/patientAppointment_error";
        }

        Appointment appointment = appointmentResult.valor();
        MedicalSlot medicalSlot = new MedicalSlot();
        medicalSlot.setMedicalProcedure(appointment.getMedicalProcedure());
        medicalSlot.setBasicHealthUnit(appointment.getPatient().getBasicHealthUnit());

        List<PatientOpenAppointmentDTO> patientOpenAppointments = appointmentService
                .findPatientOpenAppointments(appointment.getPatient().getId());
        patientOpenAppointments.removeIf(openAppt -> openAppt.appointmentId().equals(id));

        Optional<MedicalSlot> availableSlots = medicalSlotService.findAvailableSlotsV2(medicalSlot);
        int quantity = availableSlots.map(MedicalSlot::getCurrentSlots).orElse(0);

        model.addAttribute("selectedUBS", ubs);
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("appointment", appointment);
        model.addAttribute("isContemplated", false);
        model.addAttribute("availableSlots", quantity);
        model.addAttribute("medicalSlotId", medicalSlot.getId());
        model.addAttribute("patientOpenAppointments", patientOpenAppointments);

        return "queueManagement/queueFragments/patientAppointment_info";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/queue-management/v2/{id}/load")
    public String loadOpenAppointmentV2(@PathVariable Long id,
            @RequestParam(required = false) Long ubs,
            @RequestParam(required = false) Long specialty,
            @RequestParam(required = false) Long medicalProcedure,
            @RequestParam(required = false) String procedureType,
            Model model) {

        var appointmentResult = appointmentService.findByIdWithQueueDetails(id);
        if (appointmentResult.falhou()) {
            model.addAttribute("message", appointmentResult.mensagem());
            return "queueManagement/queueFragments/patientAppointment_error";
        }

        Appointment appointment = appointmentResult.valor();
        MedicalSlot medicalSlot = new MedicalSlot();
        medicalSlot.setMedicalProcedure(appointment.getMedicalProcedure());
        medicalSlot.setBasicHealthUnit(appointment.getPatient().getBasicHealthUnit());

        List<PatientOpenAppointmentDTO> patientOpenAppointments = appointmentService
                .findPatientOpenAppointments(appointment.getPatient().getId());
        patientOpenAppointments.removeIf(openAppt -> openAppt.appointmentId().equals(id));

        Optional<MedicalSlot> availableSlots = medicalSlotService.findAvailableSlotsV2(medicalSlot);
        int quantity = availableSlots.map(MedicalSlot::getCurrentSlots).orElse(0);

        model.addAttribute("selectedUBS", ubs);
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMedicalProcedure", medicalProcedure);
        model.addAttribute("selectedProcedureType", procedureType);
        model.addAttribute("appointment", appointment);
        model.addAttribute("isContemplated", false);
        model.addAttribute("availableSlots", quantity);
        model.addAttribute("medicalSlotId", availableSlots.map(MedicalSlot::getId).orElse(null));
        model.addAttribute("patientOpenAppointments", patientOpenAppointments);

        return "queueManagement/queueFragments/patientAppointment_info";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @PostMapping(value = "/queue-management/contemplate")
    public String contemplateByAdmin(@RequestParam String reason,
            @RequestParam Long ubs,
            @RequestParam Long specialty,
            @RequestParam Long appointmentId,
            @RequestParam Long medicalSlotId,
            @AuthenticationPrincipal SystemUserDetails loggedUser,
            HttpSession session,
            RedirectAttributes redirectAttributes) {

        log.info("Iniciando contemplação de paciente.");
        reauthenticationService.requireAndConsume(
                session, loggedUser, ReauthenticationService.MANUAL_CONTEMPLATION, appointmentId);
        var resultado = contemplationService.contemplateAppointmentByAdmin(appointmentId, reason, medicalSlotId, loggedUser);
        if (resultado.sucesso()) {
            redirectAttributes.addFlashAttribute("error", false);
            redirectAttributes.addFlashAttribute("message", "Paciente contemplado com sucesso.");
            log.info("Paciente [Appoinment.id={}] contemplado com sucesso pelo usuário[nome={}].", appointmentId,
                    loggedUser.getName());
        } else {
            redirectAttributes.addFlashAttribute("error", true);
            redirectAttributes.addFlashAttribute("message", resultado.mensagem());
            log.info("Erro ao contemplar paciente [Appoinment.id={}][SystemUser={}]: {}", appointmentId,
                    loggedUser.getName(),
                    resultado.mensagem());
        }

        return "redirect:/queue-management/search?basicHealthUnit=" + ubs + "&specialty=" + specialty;
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @PostMapping(value = "/queue-management/v2/contemplate")
    public String contemplateByAdminV2(@RequestParam String reason,
            @RequestParam(required = false) Long ubs,
            @RequestParam(required = false) Long specialty,
            @RequestParam(required = false) Long medicalProcedure,
            @RequestParam(required = false) String procedureType,
            @RequestParam Long appointmentId,
            @RequestParam Long medicalSlotId,
            @AuthenticationPrincipal SystemUserDetails loggedUser,
            HttpSession session,
            RedirectAttributes redirectAttributes) {

        log.info("Iniciando contemplação de paciente.");
        reauthenticationService.requireAndConsume(
                session, loggedUser, ReauthenticationService.MANUAL_CONTEMPLATION, appointmentId);
        var resultado = contemplationService.contemplateAppointmentByAdmin(appointmentId, reason,
                medicalSlotId, loggedUser);
        if (resultado.sucesso()) {
            redirectAttributes.addFlashAttribute("error", false);
            redirectAttributes.addFlashAttribute("message", "Paciente contemplado com sucesso.");
            log.info("Paciente [Appoinment.id={}] contemplado com sucesso pelo usuário[nome={}].", appointmentId,
                    loggedUser.getName());
        } else {
            redirectAttributes.addFlashAttribute("error", true);
            redirectAttributes.addFlashAttribute("message", resultado.mensagem());
            log.info("Erro ao contemplar paciente [Appoinment.id={}][SystemUser={}]: {}", appointmentId,
                    loggedUser.getName(),
                    resultado.mensagem());
        }

        UriComponentsBuilder redirectUrl = UriComponentsBuilder.fromPath("/queue-management/v2");
        if (ubs != null)
            redirectUrl.queryParam("basicHealthUnit", ubs);
        if (specialty != null)
            redirectUrl.queryParam("specialty", specialty);
        if (medicalProcedure != null)
            redirectUrl.queryParam("medicalProcedure", medicalProcedure);
        if (procedureType != null && !procedureType.isEmpty())
            redirectUrl.queryParam("procedureType", procedureType);
        return "redirect:" + redirectUrl.build().toUriString();
    }

    // Sem @PreAuthorize de propósito: só lista procedimentos (sem dado de paciente).
    @GetMapping(value = "/queue-management/v2/procedures", produces = MediaType.TEXT_HTML_VALUE)
    public String loadProcedure(@RequestParam("procedureType") String procedureType,
            @RequestParam("specialty") Long specialtyId,
            Model model) {

        List<MedicalProcedure> procedures = loadProcedures(procedureType, specialtyId);
        model.addAttribute("procedures", procedures);

        return "queueManagement/queueFragments/medical_procedures_dropdown";
    }

    // Sem @PreAuthorize de propósito: apenas redireciona para /queue-management/v2.
    @GetMapping("/queue-management/v2/clear")
    public String clearSearch() {
        return "redirect:/queue-management/v2";
    }

    private List<MedicalProcedure> loadProcedures(String procedureType, Long specialtyId) {
        if (procedureType.equals(ProcedureType.CONSULTA.toString())) {
            return appointmentService.findBySpecialtyIdAndProcedureType(specialtyId, ProcedureType.CONSULTA);
        } else if (procedureType.equals(ProcedureType.EXAME.toString())) {
            return appointmentService.findBySpecialtyIdAndProcedureType(specialtyId, ProcedureType.EXAME);
        } else {
            return appointmentService.findBySpecialtyIdAndProcedureType(specialtyId, ProcedureType.CIRURGIA);
        }
    }

    private void addFilterOptions(Model model) {
        model.addAttribute("basicHealthUnits", basicHealthUnitService.findAllUBS());
        model.addAttribute("specialties", specialtyService.findSpecialties());
    }

}
