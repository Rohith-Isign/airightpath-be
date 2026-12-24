package com.rightpath.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rightpath.dto.UsersDto;
import com.rightpath.entity.Role;
import com.rightpath.entity.UserRole;
import com.rightpath.entity.Users;
import com.rightpath.rbac.RoleName;
import com.rightpath.service.impl.UserDetailsServiceImpl;

/** Creates its schema on an empty database; fixture writes roll back with the test transaction. */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=update", "spring.sql.init.mode=never"})
@ActiveProfiles("dev")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class StaffUserResponseTest {
    @Autowired
    private UsersRepository usersRepository;
    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Test
    void staffResponseIncludesActiveRolesAndNeverPasswords() throws Exception {
        // Do not rely on bootstrap data or another test creating/populating the schema.
        Users staff = fixtureUser("staff");
        grant(staff, RoleName.ADMIN, true);
        grant(staff, RoleName.SUPER_ADMIN, true);
        grant(staff, RoleName.USER, false);
        Users formerStaff = fixtureUser("former");
        grant(formerStaff, RoleName.ADMIN, false);
        userRoleRepository.flush();

        UserDetailsServiceImpl service = new UserDetailsServiceImpl();
        ReflectionTestUtils.setField(service, "userRepository", usersRepository);
        ReflectionTestUtils.setField(service, "userRoleRepository", userRoleRepository);

        List<UsersDto> response = service.getStaffUsers();
        assertTrue(response.stream().anyMatch(user -> user.getEmail().equals(staff.getEmail())),
                "The fixture must be returned so serialization assertions cannot pass on an empty list");
        assertFalse(response.stream().anyMatch(user -> user.getEmail().equals(formerStaff.getEmail())),
                "An inactive staff grant must not make a user staff");
        // Paginated now: the role queries were rewritten to EXISTS and take a
        // Pageable, because the previous NOT IN + DISTINCT + ORDER BY form failed
        // with MySQL 1038. A page large enough to hold every staff account keeps
        // this comparing the same set it always did.
        Set<String> expected = usersRepository.findPageByActiveRoleIn(
                List.of(RoleName.ADMIN, RoleName.SUPER_ADMIN),
                PageRequest.of(0, 500, Sort.by(Sort.Direction.ASC, "email")))
                .getContent().stream()
                .map(UsersDto::getEmail).collect(Collectors.toSet());
        assertEquals(expected, response.stream().map(UsersDto::getEmail).collect(Collectors.toSet()));
        assertEquals(expected.size(), response.size());

        var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(response));
        assertTrue(json.isArray());
        for (var user : json) {
            assertFalse(user.has("password"));
            assertTrue(user.get("roles").isArray());
            Set<String> activeRoles = userRoleRepository.findActiveRolesByEmails(
                    List.of(user.get("email").asText())).stream()
                    .map(pair -> pair.role().name()).collect(Collectors.toSet());
            Set<String> returnedRoles = new java.util.HashSet<>();
            user.get("roles").forEach(role -> returnedRoles.add(role.asText()));
            assertEquals(activeRoles, returnedRoles);
            if (user.get("email").asText().equals(staff.getEmail())) {
                assertEquals(Set.of("ADMIN", "SUPER_ADMIN"), returnedRoles);
            }
            assertTrue(returnedRoles.contains("ADMIN") || returnedRoles.contains("SUPER_ADMIN"));
        }
    }

    private Users fixtureUser(String label) {
        String unique = UUID.randomUUID().toString();
        Users user = new Users();
        user.setEmail("000-" + label + "-" + unique + "@example.test");
        user.setFirstName("Fixture");
        user.setLastName("Staff");
        user.setPassword("Test-only-password!42");
        user.setMobileNumber(unique);
        return usersRepository.saveAndFlush(user);
    }

    private void grant(Users user, RoleName name, boolean active) {
        Role role = roleRepository.findByName(name).orElseGet(() -> {
            Role created = new Role();
            created.setName(name);
            return roleRepository.saveAndFlush(created);
        });
        UserRole grant = new UserRole();
        grant.setUser(user);
        grant.setRole(role);
        grant.setActive(active);
        userRoleRepository.save(grant);
    }

}
