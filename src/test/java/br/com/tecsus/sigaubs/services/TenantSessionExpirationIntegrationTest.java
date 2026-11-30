package br.com.tecsus.sigaubs.services;

import br.com.tecsus.sigaubs.security.SessionPrincipalKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Expiração de sessões com o SessionRegistry real (Spring Session JDBC) e sem transação aberta,
 * como chamam o TenantManagementController e o TenantManagementService.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TenantSessionExpirationIntegrationTest {

    @Autowired private TenantSessionService tenantSessionService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;

    @Test
    void deveApagarSessoesDoTenantSemAfetarOutrosTenantsNemAdmins() {
        String tenantOne = SessionPrincipalKey.forTenantUser(9101L, 1L);
        String tenantTwo = SessionPrincipalKey.forTenantUser(9102L, 1L);
        String admin = SessionPrincipalKey.forAdmin(9101L);
        insertSessions(tenantOne, tenantTwo, admin);

        tenantSessionService.expireTenantSessions(9101L);

        assertThat(sessionsOf(tenantOne)).isZero();
        assertThat(sessionsOf(tenantTwo)).isOne();
        assertThat(sessionsOf(admin)).isOne();
    }

    @Test
    void deveApagarSessoesDeTodosOsTenantsPreservandoAdmins() {
        String tenantOne = SessionPrincipalKey.forTenantUser(9201L, 1L);
        String tenantTwo = SessionPrincipalKey.forTenantUser(9202L, 1L);
        String admin = SessionPrincipalKey.forAdmin(9201L);
        insertSessions(tenantOne, tenantTwo, admin);

        tenantSessionService.expireTenantScopedSessions();

        assertThat(sessionsOf(tenantOne)).isZero();
        assertThat(sessionsOf(tenantTwo)).isZero();
        assertThat(sessionsOf(admin)).isOne();
    }

    private void insertSessions(String... principals) {
        long now = System.currentTimeMillis();
        transactionTemplate.executeWithoutResult(status -> {
            for (String principal : principals) {
                jdbcTemplate.update("""
                        INSERT INTO SPRING_SESSION (PRIMARY_ID, SESSION_ID, CREATION_TIME, LAST_ACCESS_TIME,
                            MAX_INACTIVE_INTERVAL, EXPIRY_TIME, PRINCIPAL_NAME)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                        now, now, 1800, now + 1_800_000, principal);
            }
        });
    }

    private long sessionsOf(String principal) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", Long.class, principal);
    }
}
