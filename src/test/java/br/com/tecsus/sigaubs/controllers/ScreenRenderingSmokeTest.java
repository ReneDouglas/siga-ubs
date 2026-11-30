package br.com.tecsus.sigaubs.controllers;

import br.com.tecsus.sigaubs.entities.Appointment;
import br.com.tecsus.sigaubs.entities.BasicHealthUnit;
import br.com.tecsus.sigaubs.entities.MedicalProcedure;
import br.com.tecsus.sigaubs.entities.MedicalSlot;
import br.com.tecsus.sigaubs.entities.Patient;
import br.com.tecsus.sigaubs.entities.Specialty;
import br.com.tecsus.sigaubs.entities.SystemAdmin;
import br.com.tecsus.sigaubs.entities.SystemRole;
import br.com.tecsus.sigaubs.entities.SystemUser;
import br.com.tecsus.sigaubs.entities.Tenant;
import br.com.tecsus.sigaubs.enums.AppointmentStatus;
import br.com.tecsus.sigaubs.enums.Priorities;
import br.com.tecsus.sigaubs.enums.ProcedureType;
import br.com.tecsus.sigaubs.enums.Roles;
import br.com.tecsus.sigaubs.enums.SocialSituationRating;
import br.com.tecsus.sigaubs.repositories.AppointmentRepository;
import br.com.tecsus.sigaubs.repositories.BasicHealthUnitRepository;
import br.com.tecsus.sigaubs.repositories.ContemplationRepository;
import br.com.tecsus.sigaubs.repositories.MedicalProcedureRepository;
import br.com.tecsus.sigaubs.repositories.MedicalSlotRepository;
import br.com.tecsus.sigaubs.repositories.PatientRepository;
import br.com.tecsus.sigaubs.repositories.SpecialtyRepository;
import br.com.tecsus.sigaubs.repositories.SystemAdminRepository;
import br.com.tecsus.sigaubs.repositories.SystemRoleRepository;
import br.com.tecsus.sigaubs.repositories.SystemUserRepository;
import br.com.tecsus.sigaubs.repositories.TenantRepository;
import br.com.tecsus.sigaubs.services.AppointmentStatusHistoryService;
import br.com.tecsus.sigaubs.services.ContemplationService;
import br.com.tecsus.sigaubs.tenancy.TenantContextHolder;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Renderiza as telas que navegam por associações entre entidades, com dados reais e sem
 * transação aberta (open-in-view=false), como em produção. Uma associação lazy acessada pelo
 * template sem ter sido carregada falha aqui com LazyInitializationException.
 *
 * <p>O dashboard fica de fora: usa funções de data do MySQL que o H2 não suporta e só trabalha
 * com DTOs.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScreenRenderingSmokeTest {

    private static final String PASSWORD = "Smoke#Test2026";
    private static final String ADMIN_HOST = "admin.sigaubs.com.br";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private SystemRoleRepository systemRoleRepository;
    @Autowired private SystemUserRepository systemUserRepository;
    @Autowired private SystemAdminRepository systemAdminRepository;
    @Autowired private BasicHealthUnitRepository basicHealthUnitRepository;
    @Autowired private SpecialtyRepository specialtyRepository;
    @Autowired private MedicalProcedureRepository medicalProcedureRepository;
    @Autowired private PatientRepository patientRepository;
    @Autowired private AppointmentRepository appointmentRepository;
    @Autowired private MedicalSlotRepository medicalSlotRepository;
    @Autowired private ContemplationRepository contemplationRepository;
    @Autowired private ContemplationService contemplationService;
    @Autowired private AppointmentStatusHistoryService historyService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private Clock clock;

    private MockMvc mockMvc;
    private MockHttpSession session;
    private Tenant tenant;
    private SystemAdmin admin;
    private String host;
    private BasicHealthUnit ubs;
    private Specialty specialty;
    private Patient waitingPatient;
    private Appointment waitingAppointment;
    private Long consultationContemplationId;
    private String suffix;

    @BeforeAll
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        suffix = UUID.randomUUID().toString().substring(0, 8);
        tenant = tenant();
        host = tenant.getSlug() + ".sigaubs.com.br";

        withTenant(() -> {
            ubs = ubs();
            specialty = specialty();
            YearMonth currentMonth = YearMonth.now(clock);
            for (ProcedureType type : ProcedureType.values()) {
                MedicalProcedure procedure = procedure(type);
                MedicalSlot slot = slot(procedure, currentMonth);
                Appointment contemplated = appointment(patient("Contemplado " + type.name()), procedure);
                var result = contemplationService.contemplateAppointmentByJob(
                        contemplated.getId(), slot.getId(), Priorities.DATA_DA_MARCACAO);
                if (result.falhou()) {
                    throw new IllegalStateException(result.mensagem());
                }
                if (type == ProcedureType.CONSULTA) {
                    waitingPatient = patient("Aguardando Fila");
                    waitingAppointment = appointment(waitingPatient, procedure);
                    historyService.registerAppointmentStatusHistory(waitingAppointment, "test");
                    consultationContemplationId = appointmentRepository.findById(contemplated.getId())
                            .orElseThrow().getContemplation().getId();
                }
            }
            systemUser("smoke-sms-" + suffix, "Gestor SMS", Roles.ROLE_SMS, null);
            systemUser("smoke-user-" + suffix, "Atendente Smoke", Roles.ROLE_USER, ubs);
            return null;
        });

        session = login("smoke-sms-" + suffix);
        admin = systemAdmin("smoke-admin-" + suffix);
    }

    @AfterAll
    void tearDown() {
        TenantContextHolder.clear();
        if (admin != null) {
            systemAdminRepository.delete(admin);
        }
        if (tenant != null) {
            tenant.setStatus("DISABLED");
            tenantRepository.saveAndFlush(tenant);
        }
    }

    @Test
    void deveRenderizarTabelasEDetalheDeContemplacoes() throws Exception {
        render("/contemplation-management/search?basicHealthUnit=" + ubs.getId()
                + "&specialty=" + specialty.getId() + "&referenceMonth=" + YearMonth.now(clock),
                "Contemplado CONSULTA", "Contemplado EXAME", "Contemplado CIRURGIA", ubs.getName());
        render("/contemplation-management/" + consultationContemplationId + "/load",
                "Contemplado CONSULTA", ubs.getName());
    }

    @Test
    void deveRenderizarFilaEDetalheDaMarcacao() throws Exception {
        render("/queue-management/v2?basicHealthUnit=" + ubs.getId() + "&specialty=" + specialty.getId(),
                waitingPatient.getName());
        render("/queue-management/v2/" + waitingAppointment.getId() + "/load", waitingPatient.getName(), ubs.getName());
    }

    @Test
    void deveRenderizarVagas() throws Exception {
        render("/medicalSlot-management", specialty.getTitle(), ubs.getName());
    }

    @Test
    void deveRenderizarTelasDePaciente() throws Exception {
        render("/patient-list?name=Aguardando", waitingPatient.getName());
        render("/patient-list/history?id=" + waitingPatient.getId());
        render("/patient-management?id=" + waitingPatient.getId(), waitingPatient.getName());
        render("/appointment-management/load?id=" + waitingPatient.getId(), waitingPatient.getName());
    }

    @Test
    void deveRenderizarEdicaoDePacienteParaUsuarioDaUbs() throws Exception {
        // Usuário que não é ADMIN/SMS vê o nome da UBS do paciente no formulário (ramo próprio do template).
        MockHttpSession ubsUserSession = login("smoke-user-" + suffix);
        mockMvc.perform(get("/patient-management?id=" + waitingPatient.getId()).header("Host", host)
                        .session(ubsUserSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(ubs.getName())));
    }

    @Test
    void deveRenderizarUsuariosEUbs() throws Exception {
        render("/systemUser-management", "Atendente Smoke");
        render("/basicHealthUnit-management", ubs.getName());
        render("/basicHealthUnit-management/systemUsers?basicHealthUnit=" + ubs.getId(), "Atendente Smoke");
    }

    @Test
    void deveManterEspecialidadesSomenteNoHostAdmin() throws Exception {
        mockMvc.perform(get("/specialty-management").header("Host", host).session(session))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/admin/specialty-management/create").header("Host", host).session(session).with(csrf())
                        .param("title", "Invasora").param("proceduresJson", "[]"))
                .andExpect(status().isForbidden());

        MockHttpSession adminSession = adminLogin();
        for (String url : List.of("/admin/specialty-management",
                "/admin/specialty-management/specialty?id=" + specialty.getId())) {
            mockMvc.perform(get(url).header("Host", ADMIN_HOST).session(adminSession))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString(specialty.getTitle())));
        }
    }

    private MockHttpSession adminLogin() throws Exception {
        var login = mockMvc.perform(post("/admin/login").header("Host", ADMIN_HOST).with(csrf())
                        .param("username", admin.getUsername())
                        .param("password", PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/tenant-management"))
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private MockHttpSession login(String username) throws Exception {
        var login = mockMvc.perform(post("/login").header("Host", host).with(csrf())
                        .param("username", username)
                        .param("password", PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private void render(String url, String... expectedTexts) throws Exception {
        var result = mockMvc.perform(get(url).header("Host", host).session(session))
                .andExpect(status().isOk());
        for (String text : expectedTexts) {
            result.andExpect(content().string(containsString(text)));
        }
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
        String slug = "smoke-" + suffix;
        Tenant created = new Tenant();
        created.setSlug(slug);
        created.setName("Tenant " + slug);
        created.setDomain(slug + ".sigaubs.com.br");
        created.setStatus("ACTIVE");
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return tenantRepository.saveAndFlush(created);
    }

    private SystemAdmin systemAdmin(String username) {
        SystemAdmin created = new SystemAdmin();
        created.setUsername(username);
        created.setPassword(passwordEncoder.encode(PASSWORD));
        created.setName("Admin Smoke");
        created.setEmail(username + "@example.com");
        created.setActive(true);
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return systemAdminRepository.saveAndFlush(created);
    }

    private BasicHealthUnit ubs() {
        BasicHealthUnit created = new BasicHealthUnit();
        created.setName("UBS Smoke " + suffix);
        created.setNeighborhood("Centro");
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return basicHealthUnitRepository.saveAndFlush(created);
    }

    private Specialty specialty() {
        Specialty created = new Specialty();
        created.setTitle("Especialidade Smoke " + suffix);
        created.setDescription("Especialidade de teste");
        created.setActive(true);
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return specialtyRepository.saveAndFlush(created);
    }

    private MedicalProcedure procedure(ProcedureType type) {
        MedicalProcedure created = new MedicalProcedure();
        created.setDescription(type.getDescription() + " Smoke");
        created.setProcedureType(type);
        created.setSpecialty(specialty);
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return medicalProcedureRepository.saveAndFlush(created);
    }

    private MedicalSlot slot(MedicalProcedure procedure, YearMonth referenceMonth) {
        MedicalSlot created = new MedicalSlot();
        created.setBasicHealthUnit(ubs);
        created.setMedicalProcedure(procedure);
        created.setReferenceMonth(referenceMonth);
        created.setTotalSlots(5);
        created.setCurrentSlots(5);
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return medicalSlotRepository.saveAndFlush(created);
    }

    private Patient patient(String name) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        Patient created = new Patient();
        created.setName(name);
        created.setSusNumber("sus-" + id);
        created.setCpf("cpf-" + id);
        created.setGender("Feminino");
        created.setBirthDate(LocalDate.of(1985, 3, 10));
        created.setSocialSituationRating(SocialSituationRating.UM_SALARIO_MINIMO);
        created.setPhoneNumber("81999999999");
        created.setAddressStreet("Rua Teste");
        created.setAddressNumber("1");
        created.setAcsName("ACS");
        created.setBasicHealthUnit(ubs);
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        return patientRepository.saveAndFlush(created);
    }

    private Appointment appointment(Patient patient, MedicalProcedure procedure) {
        Appointment created = new Appointment();
        created.setPatient(patient);
        created.setMedicalProcedure(procedure);
        created.setPriority(Priorities.ELETIVO);
        created.setStatus(AppointmentStatus.AGUARDANDO_CONTEMPLACAO);
        created.setRequestDate(LocalDateTime.now(clock).minusDays(3));
        created.setCreationUser("test");
        return appointmentRepository.saveAndFlush(created);
    }

    private void systemUser(String username, String name, Roles role, BasicHealthUnit unit) {
        SystemUser created = new SystemUser();
        created.setUsername(username);
        created.setPassword(passwordEncoder.encode(PASSWORD));
        created.setName(name);
        created.setEmail(username + "@example.com");
        created.setActive(true);
        created.setBasicHealthUnit(unit);
        created.setRoles(Set.of(role(role)));
        created.setCreationDate(LocalDateTime.now());
        created.setCreationUser("test");
        systemUserRepository.saveAndFlush(created);
    }

    private SystemRole role(Roles role) {
        return systemRoleRepository.findByRole(role.toString()).orElseGet(() -> {
            SystemRole created = new SystemRole();
            created.setRole(role.toString());
            created.setTitle(role.getDescription());
            created.setDescription(role.getDescription());
            created.setRoot(false);
            created.setCreationDate(LocalDateTime.now());
            created.setCreationUser("test");
            return systemRoleRepository.saveAndFlush(created);
        });
    }
}
