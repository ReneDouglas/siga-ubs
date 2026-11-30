package br.com.tecsus.sigaubs.controllers;

import br.com.tecsus.sigaubs.dtos.ProcedureDTO;
import br.com.tecsus.sigaubs.dtos.SpecialtyDTO;
import br.com.tecsus.sigaubs.security.SystemUserDetails;
import br.com.tecsus.sigaubs.services.SpecialtyService;
import br.com.tecsus.sigaubs.utils.SpecialtyLimits;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import jakarta.validation.Valid;
import org.springframework.validation.BindingResult;

// Especialidades e procedimentos formam um catálogo global: só o admin global os mantém.
@Controller
@RequestMapping("/admin/specialty-management")
@PreAuthorize("hasRole('ADMIN')")
public class SpecialtyController {

    private static final Logger log = LoggerFactory.getLogger(SpecialtyController.class);

    private final SpecialtyService specialtyService;
    private final ObjectMapper objectMapper;

    public SpecialtyController(SpecialtyService specialtyService) {
        this.specialtyService = specialtyService;
        objectMapper = new ObjectMapper();
    }

    @GetMapping
    public String getSpecialtiesPage(Model model) {

        model.addAttribute("specialtyDTO", new SpecialtyDTO());
        model.addAttribute("specialties", specialtyService.findSpecialties());
        model.addAttribute("procedures", List.of());

        return "specialtyManagement/specialty_management";
    }

    @GetMapping("/specialty")
    public String getSpecialtyToEdit(Model model, @RequestParam("id") Long id) {

        SpecialtyDTO specialtyDTO = specialtyService.findFetchedSpecialty(id);

        model.addAttribute("specialtyDTO", specialtyDTO);
        model.addAttribute("specialties", specialtyService.findSpecialties());
        model.addAttribute("procedures", specialtyDTO.getProcedures());

        return "specialtyManagement/specialty_management";
    }

    @PostMapping("/create")
    public String registerSpecialty(@Valid @ModelAttribute SpecialtyDTO specialtyDTO,
                                    BindingResult bindingResult,
                                    @RequestParam("proceduresJson") String proceduresJson,
                                    @AuthenticationPrincipal SystemUserDetails loggedUser,
                                    RedirectAttributes redirectAttributes) {

        try {
            if (bindingResult.hasErrors()
                    || proceduresJson.length()
                            > SpecialtyLimits.MAXIMUM_FORM_JSON_LENGTH) {
                throw new IllegalArgumentException("Dados da especialidade inválidos.");
            }
            var procedures = objectMapper.readValue(proceduresJson, new TypeReference<List<ProcedureDTO>>() {});
            specialtyDTO.setProcedures(procedures);
            var resultado = specialtyService.registerSpecialty(specialtyDTO, loggedUser);
            if (resultado.sucesso()) {
                redirectAttributes.addFlashAttribute("message", "Especialidade cadastrada com sucesso.");
                redirectAttributes.addFlashAttribute("error", false);
            } else {
                redirectAttributes.addFlashAttribute("message", "Erro ao cadastrar especialidade.");
                redirectAttributes.addFlashAttribute("error", true);
                log.error("Erro ao cadastrar especialidade: {}", resultado.mensagem());
            }
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("message", "Erro ao cadastrar especialidade.");
            redirectAttributes.addFlashAttribute("error", true);
            log.error("Erro ao cadastrar especialidade [{}].", e.getClass().getSimpleName());
        }
        return "redirect:/admin/specialty-management";
    }

    @PostMapping("/update")
    public String updateSpecialty(@Valid @ModelAttribute SpecialtyDTO specialtyDTO,
                                  BindingResult bindingResult,
                                  @RequestParam("proceduresJson") String proceduresJson,
                                  @AuthenticationPrincipal SystemUserDetails loggedUser,
                                  RedirectAttributes redirectAttributes) {

        try {
            if (bindingResult.hasErrors()
                    || proceduresJson.length()
                            > SpecialtyLimits.MAXIMUM_FORM_JSON_LENGTH) {
                throw new IllegalArgumentException("Dados da especialidade inválidos.");
            }
            var procedures = objectMapper.readValue(proceduresJson, new TypeReference<List<ProcedureDTO>>() {});
            specialtyDTO.setProcedures(procedures);
            var resultado = specialtyService.updateSpecialty(specialtyDTO, loggedUser);
            if (resultado.sucesso()) {
                redirectAttributes.addFlashAttribute("message", "Especialidade atualizada com sucesso.");
                redirectAttributes.addFlashAttribute("error", false);
            } else {
                redirectAttributes.addFlashAttribute("message", "Erro ao atualizar especialidade.");
                redirectAttributes.addFlashAttribute("error", true);
                log.error("Erro ao atualizar especialidade: {}", resultado.mensagem());
            }
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("message", "Erro ao atualizar especialidade.");
            redirectAttributes.addFlashAttribute("error", true);
            log.error("Erro ao atualizar especialidade [{}].", e.getClass().getSimpleName());
        }
        return "redirect:/admin/specialty-management";
    }

}
