package com.nexaops.backend.auth;

import com.nexaops.backend.admin.AdminAuthService;
import com.nexaops.backend.security.EntraSecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuthController.class, properties = {
        "nexaops.demo.enabled=true",
        "nexaops.demo.member.password=member-password-123",
        "nexaops.demo.admin.password=admin-password-456"
})
@Import({EntraSecurityConfiguration.class, AdminAuthService.class, LocalAccountAuthService.class})
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/demo/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }

    @Test
    void optionsArePublicAndReportConfiguredSignInMethods() throws Exception {
        mockMvc.perform(get("/api/auth/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.demoEnabled").value(true))
                .andExpect(jsonPath("$.entraConfigured").value(false))
                .andExpect(header().exists("X-Request-Id"));
    }

    @Test
    void demoMemberSessionResolvesServerSideRoleAndIsDeniedAdminRoutes() throws Exception {
        String token = login("demo.member", "member-password-123");
        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authMethod").value("DEMO"))
                .andExpect(jsonPath("$.displayName").value("Demo Member"))
                .andExpect(jsonPath("$.roles[0]").value("MEMBER"));
        mockMvc.perform(get("/api/admin/audit").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/documents").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void demoAdminSessionCarriesAdminRoleAndLogoutRevokesIt() throws Exception {
        String token = login("demo.admin", "admin-password-456");
        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("ADMIN"));
        mockMvc.perform(post("/api/auth/demo/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidCredentialsAndAnonymousCallsAreRejected() throws Exception {
        mockMvc.perform(post("/api/auth/demo/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"demo.admin\",\"password\":\"not-the-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("The username or password is incorrect."));
        mockMvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/me").header("Authorization", "Bearer demo_forged-token-value"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void callerSuppliedRequestIdIsEchoedOnlyWhenSafe() throws Exception {
        mockMvc.perform(get("/api/auth/options").header("X-Request-Id", "client-req-12345"))
                .andExpect(header().string("X-Request-Id", "client-req-12345"));
        MvcResult unsafe = mockMvc.perform(get("/api/auth/options").header("X-Request-Id", "bad id\nforged-log-line"))
                .andReturn();
        org.junit.jupiter.api.Assertions.assertNotEquals("bad id\nforged-log-line",
                unsafe.getResponse().getHeader("X-Request-Id"));
    }
}
