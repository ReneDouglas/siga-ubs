package br.com.tecsus.sigaubs.security;

import br.com.tecsus.sigaubs.enums.Roles;

import java.util.Set;
import java.util.stream.Collectors;

public record ActorContext(
        Long userId,
        String username,
        String displayName,
        Long tenantId,
        Long basicHealthUnitId,
        Set<String> authorities) {

    public static ActorContext from(SystemUserDetails user) {
        return new ActorContext(
                user.getUserId(),
                user.getLoginUsername(),
                user.getName(),
                user.getTenantId(),
                user.getBasicHealthUnitId(),
                user.getAuthorities().stream()
                        .map(authority -> authority.getAuthority())
                        .collect(Collectors.toUnmodifiableSet()));
    }

    public boolean hasRole(Roles role) {
        return authorities.contains(role.toString());
    }

    // O admin global não autentica no host do município: só o SMS enxerga todas as UBS.
    public boolean canAccessAllBasicHealthUnits() {
        return hasRole(Roles.ROLE_SMS);
    }
}
