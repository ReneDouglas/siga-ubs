package br.com.tecsus.sigaubs.controllers;

import br.com.tecsus.sigaubs.entities.BasicHealthUnit;
import br.com.tecsus.sigaubs.entities.Specialty;
import br.com.tecsus.sigaubs.enums.ProcedureType;
import br.com.tecsus.sigaubs.security.SystemUserDetails;
import br.com.tecsus.sigaubs.services.BasicHealthUnitService;
import br.com.tecsus.sigaubs.services.ContemplationService;
import br.com.tecsus.sigaubs.services.SpecialtyService;
import br.com.tecsus.sigaubs.utils.PaginationPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Clock;
import java.time.YearMonth;
import java.util.List;


@Controller
public class ContemplationController {

    private static final Logger log = LoggerFactory.getLogger(ContemplationController.class);

    private final ContemplationService contemplationService;
    private final Clock clock;
    private final BasicHealthUnitService basicHealthUnitService;
    private final SpecialtyService specialtyService;

    public ContemplationController(BasicHealthUnitService basicHealthUnitService, SpecialtyService specialtyService,
            ContemplationService contemplationService, Clock clock) {
        this.contemplationService = contemplationService;
        this.clock = clock;
        this.basicHealthUnitService = basicHealthUnitService;
        this.specialtyService = specialtyService;
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/contemplation-management")
    public String getContemplationPage(Model model) {

        var consultas = contemplationService
                .findContemplationsByUBSAndSpecialty(
                        ProcedureType.CONSULTA,
                        null,
                        null,
                        "",
                        "",
                        PaginationPolicy.defaultPageRequest());
        var exames = contemplationService
                .findContemplationsByUBSAndSpecialty(
                        ProcedureType.EXAME,
                        null,
                        null,
                        "",
                        "",
                        PaginationPolicy.defaultPageRequest());
        var cirurgias = contemplationService
                .findContemplationsByUBSAndSpecialty(
                        ProcedureType.CIRURGIA,
                        null,
                        null,
                        YearMonth.now(clock).toString(),
                        "",
                        PaginationPolicy.defaultPageRequest());

        addFilterOptions(model);
        model.addAttribute("consultasPage", consultas);
        model.addAttribute("examesPage", exames);
        model.addAttribute("cirurgiasPage", cirurgias);
        model.addAttribute("hide", "hidden");
        return "contemplationManagement/contemplation_management";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/contemplation-management/search")
    public String loadSearchContemplations(@RequestParam(required = false) Long basicHealthUnit,
                                           @RequestParam(required = false) Long specialty,
                                           @RequestParam(required = false) String referenceMonth,
                                           @RequestParam(required = false) String status,
                                           Model model) {


        var consultas = contemplationService
                .findContemplationsByUBSAndSpecialty(
                        ProcedureType.CONSULTA,
                        basicHealthUnit,
                        specialty,
                        referenceMonth,
                        status,
                        PaginationPolicy.defaultPageRequest());
        var exames = contemplationService
                .findContemplationsByUBSAndSpecialty(
                        ProcedureType.EXAME,
                        basicHealthUnit,
                        specialty,
                        referenceMonth,
                        status,
                        PaginationPolicy.defaultPageRequest());
        var cirurgias = contemplationService
                .findContemplationsByUBSAndSpecialty(
                        ProcedureType.CIRURGIA,
                        basicHealthUnit,
                        specialty,
                        referenceMonth,
                        status,
                        PaginationPolicy.defaultPageRequest());

        model.addAttribute("selectedUBS", basicHealthUnit);
        model.addAttribute("basicHealthUnits", basicHealthUnitService.findAllUBS());
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMonth", referenceMonth);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("specialties", specialtyService.findSpecialties());
        model.addAttribute("consultasPage", consultas);
        model.addAttribute("examesPage", exames);
        model.addAttribute("cirurgiasPage", cirurgias);
        model.addAttribute("hide", "hidden");

        return "contemplationManagement/contemplation_management";
        /*return List.of(
                new ModelAndView("contemplationManagement/contemplationFragments/contemplation-tabs :: consultas-datatable",
                        Map.of("consultasPage", consultas)),
                new ModelAndView("contemplationManagement/contemplationFragments/contemplation-tabs :: exames-datatable",
                        Map.of("examesPage", exames)),
                new ModelAndView("contemplationManagement/contemplationFragments/contemplation-tabs :: cirurgias-datatable",
                        Map.of("cirurgiasPage", cirurgias))
        );*/
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/contemplation-management/paginated")
    public String getMedicalSlotsPaginated(Model model,
                                           @RequestParam(value = "page", defaultValue = "0", required = false) int currentPage,
                                           @RequestParam(value = "consultasPageSize", defaultValue = ""
                                                   + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int consultasPageSize,
                                           @RequestParam(value = "examesPageSize", defaultValue = ""
                                                   + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int examesPageSize,
                                           @RequestParam(value = "cirurgiasPageSize", defaultValue = ""
                                                   + PaginationPolicy.DEFAULT_PAGE_SIZE, required = false) int cirurgiasPageSize,
                                           @RequestParam(value = "ubs", required = false) Long ubs,
                                           @RequestParam(value = "specialty", required = false) Long specialty,
                                           @RequestParam(value = "month", required = false) String referenceMonth,
                                           @RequestParam(value = "type") String procedureType,
                                           @RequestParam(value = "status", required = false) String status) {

        model.addAttribute("selectedUBS", ubs);
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMonth", referenceMonth);
        model.addAttribute("selectedStatus", status);

        if (procedureType.equals(ProcedureType.CONSULTA.toString())) {
            model.addAttribute("consultasPage", contemplationService
                    .findContemplationsByUBSAndSpecialty(
                            ProcedureType.CONSULTA,
                            ubs,
                            specialty,
                            referenceMonth,
                            status,
                            PaginationPolicy.pageRequest(currentPage, consultasPageSize)));
            return "contemplationManagement/contemplationFragments/consultas_datatable";
        } else if (procedureType.equals(ProcedureType.EXAME.toString())) {
            model.addAttribute("examesPage", contemplationService
                    .findContemplationsByUBSAndSpecialty(
                            ProcedureType.EXAME,
                            ubs,
                            specialty,
                            referenceMonth,
                            status,
                            PaginationPolicy.pageRequest(currentPage, examesPageSize)));
            return "contemplationManagement/contemplationFragments/exames_datatable";
        } else if (procedureType.equals(ProcedureType.CIRURGIA.toString())) {
            model.addAttribute("cirurgiasPage", contemplationService
                    .findContemplationsByUBSAndSpecialty(
                            ProcedureType.CIRURGIA,
                            ubs,
                            specialty,
                            referenceMonth,
                            status,
                            PaginationPolicy.pageRequest(currentPage, cirurgiasPageSize)));
            return "contemplationManagement/contemplationFragments/cirurgias_datatable";

        }
        return "contemplationManagement/contemplation_management";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @GetMapping("/contemplation-management/{id}/load")
    public String loadContemplated(@PathVariable Long id,
                                   @RequestParam(required = false) Long ubs,
                                   @RequestParam(required = false) Long specialty,
                                   @RequestParam(required = false) String month,
                                   Model model) {

        model.addAttribute("selectedUBS", ubs);
        model.addAttribute("selectedSpecialty", specialty);
        model.addAttribute("selectedMonth", month);
        model.addAttribute("contemplated", contemplationService.loadContemplatedById(id));
        model.addAttribute("isContemplated", true);

        return "queueManagement/queueFragments/patientAppointment_info";
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @PostMapping(value = "/contemplation-management/cancel")
    public String cancelContemplation(@RequestParam("reason") String reason,
                                      @RequestParam(required = false) Long ubs,
                                      @RequestParam(required = false) Long specialty,
                                      @RequestParam(required = false) String month,
                                      @RequestParam Long contemplationId,
                                      @AuthenticationPrincipal SystemUserDetails loggedUser,
                                      RedirectAttributes redirectAttributes) {

        log.info("Cancelando contemplação[id={}] pelo usuário[nome={}].", contemplationId, loggedUser.getName());
        var resultado = contemplationService.cancelContemplationByAdmin(contemplationId, reason, loggedUser);
        if (resultado.sucesso()) {
            redirectAttributes.addFlashAttribute("error", false);
            redirectAttributes.addFlashAttribute("message", "Contemplação cancelada com sucesso.");
            log.info("Contemplação[id={}] cancelada com sucesso pelo usuário[nome={}].", contemplationId, loggedUser.getName());
        } else {
            redirectAttributes.addFlashAttribute("error", true);
            redirectAttributes.addFlashAttribute("message", "Erro ao cancelar contemplação.");
            log.error("Erro ao cancelar contemplação: {}", resultado.mensagem());
        }

        UriComponentsBuilder redirectURL = UriComponentsBuilder.fromPath("/contemplation-management/search");

        if (ubs != null) redirectURL.queryParam("basicHealthUnit", ubs);
        if (specialty != null) redirectURL.queryParam("specialty", specialty);
        if (month != null && !month.isEmpty()) redirectURL.queryParam("referenceMonth", month);

        return "redirect:" + redirectURL.toUriString();
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'SMS')")
    @PostMapping(value = "/contemplation-management/confirm")
    public String confirmContemplation(@RequestParam(required = false) Long ubs,
                                       @RequestParam(required = false) Long specialty,
                                       @RequestParam(required = false) String month,
                                       @RequestParam Long contemplationId,
                                       @AuthenticationPrincipal SystemUserDetails loggedUser,
                                       RedirectAttributes redirectAttributes) {

        var resultado = contemplationService.confirmContemplationByAdmin(contemplationId, loggedUser);
        if (resultado.sucesso()) {
            redirectAttributes.addFlashAttribute("error", false);
            redirectAttributes.addFlashAttribute("message", "Contemplação confirmada com sucesso.");
            log.info("Contemplação[id={}] confirmada com sucesso pelo usuário[nome={}].", contemplationId, loggedUser.getName());
        } else {
            redirectAttributes.addFlashAttribute("error", true);
            redirectAttributes.addFlashAttribute("message", "Erro ao confirmar contemplação.");
            log.error("Erro ao confirmar contemplação: {}", resultado.mensagem());
        }

        UriComponentsBuilder redirectURL = UriComponentsBuilder.fromPath("/contemplation-management/search");

        if (ubs != null) redirectURL.queryParam("basicHealthUnit", ubs);
        if (specialty != null) redirectURL.queryParam("specialty", specialty);
        if (month != null && !month.isEmpty()) redirectURL.queryParam("referenceMonth", month);

        return "redirect:" + redirectURL.toUriString();
    }

    private void addFilterOptions(Model model) {
        model.addAttribute("basicHealthUnits", basicHealthUnitService.findAllUBS());
        model.addAttribute("specialties", specialtyService.findSpecialties());
    }

}
