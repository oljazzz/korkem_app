package kz.korkem.invoice;

import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
@Import(PostgresTestConfig.class)
class ApiIntegrationTest {

    @Autowired
    WebApplicationContext ctx;

    MockMvc mvc;

    @Autowired
    org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(ctx).apply(springSecurity()).build();
    }

    private String login() throws Exception {
        return login("admin", "admin");
    }

    private String login(String username, String password) throws Exception {
        String setCookie = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Set-Cookie");
        return "Bearer " + cookieValue(setCookie);
    }

    private static String cookieValue(String setCookie) {
        return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
    }

    private String createUser(String admin, String username, String role) throws Exception {
        String body = mvc.perform(post("/api/users").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"secret-123\",\"role\":\"" + role
                                + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value(role))
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andReturn().getResponse().getContentAsString();
        // As if the user had already replaced the temporary password (that flow has its own test)
        jdbc.update("update app_user set must_change_password = false where username = :u", java.util.Map.of("u", username));
        return extract(body, "id");
    }

    private String loginCookie(String username, String password) throws Exception {
        return cookieValue(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Set-Cookie"));
    }

    private static String extract(String json, String field) {
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*\"?([^\",}]+)").matcher(json);
        if (!m.find()) throw new AssertionError(field + " not in " + json);
        return m.group(1);
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void rejectsAnonymousAndWrongPassword() throws Exception {
        mvc.perform(get("/api/clients")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void fullInvoiceFlow() throws Exception {
        String auth = login();

        String cat = mvc.perform(post("/api/categories").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Эмаль\",\"sortOrder\":1}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String catId = extract(cat, "id");

        String prod = mvc.perform(post("/api/products").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":" + catId + ",\"name\":\"646 растворитель 3.7л\",\"price\":3800}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.categoryName").value("Эмаль"))
                .andReturn().getResponse().getContentAsString();
        String prodId = extract(prod, "id");

        String client = mvc.perform(post("/api/clients").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ип.Анар\",\"address\":\"Капчагай Алга рынок\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String clientId = extract(client, "id");

        String inv = mvc.perform(post("/api/invoices").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productId\":" + prodId
                                + ",\"price\":3800,\"quantity\":4}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(greaterThan(0)))
                .andExpect(jsonPath("$.clientName").value("ип.Анар - Капчагай Алга рынок"))
                .andExpect(jsonPath("$.lines[0].total").value(15200.00))
                .andExpect(jsonPath("$.lines[0].vat").value(1628.57))
                .andExpect(jsonPath("$.lines[0].categoryName").value("Эмаль"))
                .andExpect(jsonPath("$.lines[0].unitLabel").value("дана"))
                .andReturn().getResponse().getContentAsString();
        String invId = extract(inv, "id");

        mvc.perform(get("/api/invoices").param("q", "Анар").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(Integer.parseInt(invId)));

        String today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Almaty")).toString();
        mvc.perform(get("/api/reports/sales").param("from", today).param("to", today).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceCount").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.rows[?(@.productName == '646 растворитель 3.7л')].quantity").value(hasItem(4.0)))
                .andExpect(jsonPath("$.rows[?(@.productName == '646 растворитель 3.7л')].avgPrice").value(hasItem(3800.0)));
        mvc.perform(get("/api/reports/sales").param("invoiceIds", invId).header("Authorization", auth))
                .andExpect(jsonPath("$.invoiceCount").value(1))
                .andExpect(jsonPath("$.total").value(15200.0));
        mvc.perform(get("/api/reports/dashboard").param("from", today).param("to", today).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granularity").value("day"))
                .andExpect(jsonPath("$.current.invoices").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.topClients[0].name").exists());
        mvc.perform(get("/api/settings").header("Authorization", auth))
                .andExpect(jsonPath("$.company.name").value("Körkem ЖШС"))
                .andExpect(jsonPath("$.vatRate").value(12));

        mvc.perform(get("/api/invoices").param("from", today).param("to", today).header("Authorization", auth))
                .andExpect(jsonPath("$.items[?(@.id == " + invId + ")]").exists());
        String yesterday = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Almaty")).minusDays(1).toString();
        mvc.perform(get("/api/invoices").param("to", yesterday).header("Authorization", auth))
                .andExpect(jsonPath("$.items[?(@.id == " + invId + ")]").doesNotExist());

        // A client with invoices cannot be deleted
        mvc.perform(delete("/api/clients/" + clientId).header("Authorization", auth))
                .andExpect(status().isConflict());

        // Deleting a product keeps its name on existing invoices
        mvc.perform(delete("/api/products/" + prodId).header("Authorization", auth))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/invoices/" + invId).header("Authorization", auth))
                .andExpect(jsonPath("$.lines[0].productName").value("646 растворитель 3.7л"))
                .andExpect(jsonPath("$.lines[0].productId").value(nullValue()));
    }

    @Test
    void validationErrors() throws Exception {
        String auth = login();
        mvc.perform(post("/api/invoices").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":null,\"lines\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.clientId").exists())
                .andExpect(jsonPath("$.fields.lines").exists());
        mvc.perform(post("/api/products").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.name").exists())
                .andExpect(jsonPath("$.fields.price").exists());
    }

    @Test
    void invoiceDateCanBeBackdatedButNotFuture() throws Exception {
        String auth = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Күн клиенті\"}"))
                .andReturn().getResponse().getContentAsString(), "id");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Almaty"));
        String lines = ",\"lines\":[{\"productName\":\"Бояу\",\"price\":100,\"quantity\":1}]}";

        // Backdated on create: noon of that day in Almaty (07:00 UTC)
        String inv = mvc.perform(post("/api/invoices").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"date\":\"" + today.minusDays(3) + "\"" + lines))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdAt").value(startsWith(today.minusDays(3) + "T07:00")))
                .andReturn().getResponse().getContentAsString();
        String invId = extract(inv, "id");

        // Changed on update
        mvc.perform(put("/api/invoices/" + invId).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"date\":\"" + today.minusDays(10) + "\"" + lines))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdAt").value(startsWith(today.minusDays(10).toString())));

        // Future dates are rejected
        mvc.perform(put("/api/invoices/" + invId).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"date\":\"" + today.plusDays(1) + "\"" + lines))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Жүкқұжат күні болашақта болмауы керек"));
    }

    @Test
    void managerRoleIsRestricted() throws Exception {
        String admin = login();
        createUser(admin, "manager1", "MANAGER");
        String manager = login("manager1", "secret-123");

        mvc.perform(get("/api/auth/me").header("Authorization", manager))
                .andExpect(jsonPath("$.role").value("MANAGER"));
        mvc.perform(get("/api/users").header("Authorization", manager))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").exists());

        String client = mvc.perform(post("/api/clients").header("Authorization", manager)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Менеджер клиенті\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String clientId = extract(client, "id");
        String inv = mvc.perform(post("/api/invoices").header("Authorization", manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Бояу\",\"price\":1000,\"quantity\":2}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdBy").value("manager1"))
                .andReturn().getResponse().getContentAsString();

        mvc.perform(delete("/api/invoices/" + extract(inv, "id")).header("Authorization", manager))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/clients/" + clientId).header("Authorization", manager))
                .andExpect(status().isForbidden());
    }

    @Test
    void deactivatedUserTokenStopsWorking() throws Exception {
        String admin = login();
        String id = createUser(admin, "temp1", "MANAGER");
        String temp = login("temp1", "secret-123");
        mvc.perform(get("/api/clients").header("Authorization", temp)).andExpect(status().isOk());

        mvc.perform(put("/api/users/" + id).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"temp1\",\"role\":\"MANAGER\",\"active\":false}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/clients").header("Authorization", temp)).andExpect(status().isUnauthorized());
    }

    @Test
    void cannotRemoveLastAdminOrUseWeakPassword() throws Exception {
        String admin = login();
        String me = mvc.perform(get("/api/auth/me").header("Authorization", admin))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(put("/api/users/" + extract(me, "id")).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"role\":\"MANAGER\",\"active\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/users").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"weak\",\"password\":\"123\",\"role\":\"MANAGER\",\"active\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.password").exists());
    }

    @Test
    void authCookieIsHttpOnlyAndWorksAlone() throws Exception {
        var res = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin\",\"remember\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn().getResponse();
        String setCookie = res.getHeader("Set-Cookie");
        org.junit.jupiter.api.Assertions.assertTrue(setCookie.contains("HttpOnly"), setCookie);
        org.junit.jupiter.api.Assertions.assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
        org.junit.jupiter.api.Assertions.assertTrue(setCookie.contains("Max-Age="), setCookie);

        var cookie = new jakarta.servlet.http.Cookie("korkem_token", cookieValue(setCookie));
        mvc.perform(get("/api/auth/me").cookie(cookie)).andExpect(status().isOk());

        // A stale cookie does not block signing in again
        var stale = new jakarta.servlet.http.Cookie("korkem_token", "garbage");
        mvc.perform(post("/api/auth/login").cookie(stale).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin\"}"))
                .andExpect(status().isOk());

        String cleared = mvc.perform(post("/api/auth/logout").cookie(cookie))
                .andExpect(status().isNoContent()).andReturn().getResponse().getHeader("Set-Cookie");
        org.junit.jupiter.api.Assertions.assertTrue(cleared.contains("Max-Age=0"), cleared);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void repeatedFailedLoginsAreThrottled(CapturedOutput out) throws Exception {
        String admin = login();
        createUser(admin, "victim1", "MANAGER");
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"victim1\",\"password\":\"wrong-pass\"}"))
                    .andExpect(status().isUnauthorized());
        }
        // Even the correct password is refused while blocked
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"victim1\",\"password\":\"secret-123\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        // A warning the alerting policy emails on, without the password that was typed
        org.hamcrest.MatcherAssert.assertThat(out.getAll(), allOf(containsString("LOGIN_ALERT"), not(containsString("wrong-pass"))));
    }

    @Test
    void auditLogRecordsWhoChangedWhat() throws Exception {
        String admin = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Аудит клиенті\",\"phone\":\"87010000001\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        mvc.perform(put("/api/clients/" + clientId).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Аудит клиенті\",\"phone\":\"87010000002\"}"))
                .andExpect(status().isOk());
        // Saving without changes logs nothing
        mvc.perform(put("/api/clients/" + clientId).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Аудит клиенті\",\"phone\":\"87010000002\"}"))
                .andExpect(status().isOk());

        String invId = extract(createInvoice(admin, clientId, 1000, 2), "id");
        mvc.perform(put("/api/invoices/" + invId).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Тауар\",\"price\":1000,\"quantity\":3}]}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/invoices/" + invId).header("Authorization", admin)).andExpect(status().isNoContent());

        mvc.perform(get("/api/audit").param("entityType", "CLIENT").param("entityId", clientId).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].action").value("UPDATE"))
                .andExpect(jsonPath("$.items[0].username").value("admin"))
                .andExpect(jsonPath("$.items[0].changes.phone.old").value("87010000001"))
                .andExpect(jsonPath("$.items[0].changes.phone.new").value("87010000002"))
                .andExpect(jsonPath("$.items[0].changes.name").doesNotExist())
                .andExpect(jsonPath("$.items[1].action").value("CREATE"));

        // The deleted invoice keeps its last state, lines included
        mvc.perform(get("/api/audit").param("entityType", "INVOICE").param("entityId", invId).header("Authorization", admin))
                .andExpect(jsonPath("$.items[*].action").value(contains("DELETE", "UPDATE", "CREATE")))
                .andExpect(jsonPath("$.items[0].entityLabel").value(startsWith("№ ")))
                .andExpect(jsonPath("$.items[0].changes.lines.old[0]").value("Тауар — 3 дана × 1000 = 3000"))
                .andExpect(jsonPath("$.items[1].changes.total.old").value(2000))
                .andExpect(jsonPath("$.items[1].changes.total.new").value(3000));

        // Admins only, and entries cannot be rewritten even from SQL
        createUser(admin, "auditor1", "MANAGER");
        mvc.perform(get("/api/audit").header("Authorization", login("auditor1", "secret-123")))
                .andExpect(status().isForbidden());
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
                () -> jdbc.update("update audit_log set username = 'x'", java.util.Map.of()));
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
                () -> jdbc.update("delete from audit_log", java.util.Map.of()));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void auditEntriesReachTheLogAndManyDeletesRaiseAnAlert(CapturedOutput out) throws Exception {
        String admin = login();
        createUser(admin, "bulk1", "ADMIN");
        String bulk = login("bulk1", "secret-123");
        for (int i = 1; i <= 3; i++) {
            String id = extract(mvc.perform(post("/api/clients").header("Authorization", bulk).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Жаппай " + i + "\"}"))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
            mvc.perform(delete("/api/clients/" + id).header("Authorization", bulk)).andExpect(status().isNoContent());
            // Two deletes are below the threshold (3 in application-test.yml)
            if (i == 2) org.junit.jupiter.api.Assertions.assertFalse(out.getAll().contains("MASS_CHANGE user=bulk1"));
        }
        // Every committed entry is mirrored to the log as one JSON line (kept apart from the database on Cloud Run)
        org.hamcrest.MatcherAssert.assertThat(out.getAll(), allOf(
                containsString("AUDIT {\"at\":"),
                containsString("\"user\":\"bulk1\",\"action\":\"DELETE\",\"type\":\"CLIENT\""),
                containsString("\"label\":\"Жаппай 3\""),
                containsString("MASS_CHANGE user=bulk1 deleted=3 within=10min")));
    }

    @Test
    void twoStepLoginNeedsTheAppCodeOrARecoveryCode() throws Exception {
        String admin = login();
        String id = createUser(admin, "tfa1", "ADMIN");
        String tfa = login("tfa1", "secret-123");
        String secret = extract(mvc.perform(post("/api/auth/2fa/setup").header("Authorization", tfa))
                .andExpect(status().isOk()).andExpect(jsonPath("$.uri").value(startsWith("otpauth://totp/")))
                .andReturn().getResponse().getContentAsString(), "secret");
        byte[] key = kz.korkem.invoice.util.Totp.unbase32(secret);
        long step = kz.korkem.invoice.util.Totp.step(java.time.Instant.now());
        String now = kz.korkem.invoice.util.Totp.code(key, step);
        String wrong = now.equals("000000") ? "111111" : "000000";

        mvc.perform(post("/api/auth/2fa/enable").header("Authorization", tfa).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + wrong + "\"}")).andExpect(status().isBadRequest());
        String codes = mvc.perform(post("/api/auth/2fa/enable").header("Authorization", tfa).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + now + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.codes.length()").value(8))
                .andReturn().getResponse().getContentAsString();
        String recovery = extract(codes.replace("\"codes\":[", "\"first\":"), "first");

        // The right password alone is not enough; the form is told to ask for the code
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.fields.totp").exists())
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\",\"code\":\"" + wrong + "\"}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.fields.totp").exists());
        // The code that turned it on was used up; the next one works
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\",\"code\":\"" + now + "\"}"))
                .andExpect(status().isUnauthorized());
        String next = kz.korkem.invoice.util.Totp.code(key, step + 1);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\",\"code\":\"" + next + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.twoFactor").value(true));
        // A recovery code opens one login, typed in any case
        String upper = recovery.toUpperCase(java.util.Locale.ROOT);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\",\"code\":\"" + upper + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\",\"code\":\"" + recovery + "\"}"))
                .andExpect(status().isUnauthorized());
        // The key is stored encrypted, never as the app has it
        String stored = jdbc.queryForObject("select totp_secret from app_user where username = 'tfa1'", java.util.Map.of(), String.class);
        org.junit.jupiter.api.Assertions.assertFalse(stored.contains(secret));

        // A lost phone: an admin turns it off, and the old session ends
        mvc.perform(post("/api/users/" + id + "/reset-2fa").header("Authorization", admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization", tfa)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tfa1\",\"password\":\"secret-123\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.twoFactor").value(false));
        mvc.perform(get("/api/audit").param("entityType", "USER").param("entityId", id).header("Authorization", admin))
                .andExpect(jsonPath("$.items[*].changes.twoFactor.new").value(hasItems(true, false)));
    }

    private String json(String auth, org.springframework.test.web.servlet.RequestBuilder req, int status) throws Exception {
        return mvc.perform(req).andExpect(status().is(status)).andReturn().getResponse().getContentAsString();
    }

    private String createInvoice(String auth, String clientId, int price, int qty) throws Exception {
        return mvc.perform(post("/api/invoices").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Тауар\",\"price\":" + price
                                + ",\"quantity\":" + qty + "}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void clientCardShowsHistoryDebtAndLastInvoice() throws Exception {
        String auth = login();
        String client = mvc.perform(post("/api/clients").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ип.Карта\",\"phone\":\"+7 701 111 22 33\",\"city\":\"Узынагаш\",\"openingDebt\":5000}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.debt").value(5000))
                .andReturn().getResponse().getContentAsString();
        String clientId = extract(client, "id");

        // Search by phone digits regardless of spacing
        mvc.perform(get("/api/clients").param("q", "7011112233").header("Authorization", auth))
                .andExpect(jsonPath("$.items[0].id").value(Integer.parseInt(clientId)));

        createInvoice(auth, clientId, 1000, 2);
        String last = createInvoice(auth, clientId, 500, 3);

        mvc.perform(get("/api/clients/" + clientId + "/summary").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceCount").value(2))
                .andExpect(jsonPath("$.total").value(3500))
                .andExpect(jsonPath("$.client.debt").value(8500))
                .andExpect(jsonPath("$.recentInvoices.length()").value(2))
                .andExpect(jsonPath("$.recentInvoices[0].status").value("UNPAID"))
                .andExpect(jsonPath("$.topProducts[0].name").value("Тауар"));

        mvc.perform(get("/api/clients/" + clientId + "/last-invoice").header("Authorization", auth))
                .andExpect(jsonPath("$.id").value(Integer.parseInt(extract(last, "id"))))
                .andExpect(jsonPath("$.lines[0].quantity").value(3));

        mvc.perform(get("/api/clients/debtors").header("Authorization", auth))
                .andExpect(jsonPath("$.debtors[?(@.client.id == " + clientId + ")].debt").value(contains(8500.0)));
    }

    @Test
    void paymentsTrackWhatIsOwed() throws Exception {
        String admin = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Төлем клиенті\"}"))
                .andReturn().getResponse().getContentAsString(), "id");
        String invId = extract(createInvoice(admin, clientId, 1000, 10), "id");

        // Partial payment
        String pay = mvc.perform(post("/api/invoices/" + invId + "/payments").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":4000,\"method\":\"TRANSFER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.methodLabel").value("Аударым"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get("/api/invoices/" + invId).header("Authorization", admin))
                .andExpect(jsonPath("$.status").value("PARTIAL"))
                .andExpect(jsonPath("$.paid").value(4000))
                .andExpect(jsonPath("$.due").value(6000));
        mvc.perform(get("/api/invoices").param("dueOnly", "true").param("clientId", clientId).header("Authorization", admin))
                .andExpect(jsonPath("$.items.length()").value(1));

        // Overpayment, total below what was paid, and deleting a paid invoice are refused
        mvc.perform(post("/api/invoices/" + invId + "/payments").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":6000.01}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/invoices/" + invId).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Тауар\",\"price\":100,\"quantity\":1}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/invoices/" + invId).header("Authorization", admin))
                .andExpect(status().isBadRequest());

        // Paying the rest settles it
        mvc.perform(post("/api/invoices/" + invId + "/payments").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":6000}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/invoices/" + invId).header("Authorization", admin))
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.due").value(0));
        mvc.perform(get("/api/invoices").param("dueOnly", "true").param("clientId", clientId).header("Authorization", admin))
                .andExpect(jsonPath("$.items.length()").value(0));

        // Only admins delete payments
        createUser(admin, "cashier1", "MANAGER");
        String manager = login("cashier1", "secret-123");
        mvc.perform(delete("/api/payments/" + extract(pay, "id")).header("Authorization", manager))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/payments/" + extract(pay, "id")).header("Authorization", admin))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/invoices/" + invId + "/payments").header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void companySettingsAreEditableByAdminsOnly() throws Exception {
        String admin = login();
        createUser(admin, "clerk1", "MANAGER");
        String manager = login("clerk1", "secret-123");
        String body = "{\"name\":\"Körkem ЖШС\",\"bin\":\"123456789012\",\"address\":\"Алматы\",\"phone\":\"+7 701 000 00 00\","
                + "\"chiefAccountant\":\"Бухгалтер А.\",\"releaseAllowedBy\":\"Директор Б.\"}";

        mvc.perform(put("/api/settings/company").header("Authorization", manager)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/settings/company").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content(body.replace("123456789012", "12345")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.bin").exists());
        mvc.perform(put("/api/settings/company").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(get("/api/settings").header("Authorization", manager))
                .andExpect(jsonPath("$.company.bin").value("123456789012"))
                .andExpect(jsonPath("$.company.releaseAllowedBy").value("Директор Б."));
    }

    @Test
    void mergeKeepsTheClientWithTheNewestInvoice() throws Exception {
        String admin = login();
        String older = extract(mvc.perform(post("/api/clients").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ип.Берик\",\"phone\":\"+7 705 189 91 49\",\"city\":\"Капчагай\",\"openingDebt\":1000}"))
                .andReturn().getResponse().getContentAsString(), "id");
        String newer = extract(mvc.perform(post("/api/clients").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ип.Берик Алга\",\"phone\":\"87051899149, +7 701 000 11 22\",\"openingDebt\":500}"))
                .andReturn().getResponse().getContentAsString(), "id");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Almaty"));
        String lines = ",\"lines\":[{\"productName\":\"Бояу\",\"price\":100,\"quantity\":1}]}";
        // The record created first has the newer invoice, so it must win regardless of id order
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":" + newer + ",\"date\":\"" + today.minusDays(30) + "\"" + lines)).andExpect(status().isCreated());
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":" + newer + ",\"date\":\"" + today.minusDays(20) + "\"" + lines)).andExpect(status().isCreated());
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":" + older + lines)).andExpect(status().isCreated());

        mvc.perform(get("/api/clients/duplicates").header("Authorization", admin))
                .andExpect(jsonPath("$[?(@[0].client.id == " + older + " && @[1].client.id == " + newer + ")]").exists());
        mvc.perform(get("/api/clients/merge-plan").param("clientId", newer).param("otherId", older).header("Authorization", admin))
                .andExpect(jsonPath("$.primary.client.id").value(Integer.parseInt(older)))
                .andExpect(jsonPath("$.secondary.invoiceCount").value(2));
        mvc.perform(get("/api/clients/merge-plan").param("clientId", older).param("otherId", older).header("Authorization", admin))
                .andExpect(status().isBadRequest());

        createUser(admin, "merger1", "MANAGER");
        String manager = login("merger1", "secret-123");
        String body = "{\"clientId\":" + newer + ",\"otherId\":" + older + "}";
        mvc.perform(post("/api/clients/merge").header("Authorization", manager).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/clients/merge").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primary.id").value(Integer.parseInt(older)))
                .andExpect(jsonPath("$.movedInvoices").value(2))
                .andExpect(jsonPath("$.removedName").value("ип.Берик Алга"))
                .andExpect(jsonPath("$.primary.name").value("ип.Берик"))
                .andExpect(jsonPath("$.primary.phone").value("+7 705 189 91 49, +7 701 000 11 22"))
                .andExpect(jsonPath("$.primary.city").value("Капчагай"))
                .andExpect(jsonPath("$.primary.openingDebt").value(1500))
                .andExpect(jsonPath("$.primary.debt").value(1800));
        mvc.perform(get("/api/clients/" + newer).header("Authorization", admin)).andExpect(status().isNotFound());
        mvc.perform(get("/api/clients/" + older + "/summary").header("Authorization", admin))
                .andExpect(jsonPath("$.invoiceCount").value(3));
    }

    @Test
    void listSummaryCityFilterAndShortLabels() throws Exception {
        String auth = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"ип.Сауле 8 701 222 33 44\",\"address\":\"Талгар рынок 87012223344\",\"phone\":\"+7 701 222 33 44\",\"city\":\"Талгар-тест\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.label").value("ип.Сауле"))
                .andExpect(jsonPath("$.place").value("Талгар-тест"))
                .andReturn().getResponse().getContentAsString(), "id");
        String inv = extract(createInvoice(auth, clientId, 1000, 3), "id");
        createInvoice(auth, clientId, 500, 2);
        mvc.perform(post("/api/invoices/" + inv + "/payments").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1000}")).andExpect(status().isCreated());

        mvc.perform(get("/api/invoices").param("clientId", clientId).header("Authorization", auth))
                .andExpect(jsonPath("$.items[0].clientName").value("ип.Сауле"))
                .andExpect(jsonPath("$.items[0].clientPlace").value("Талгар-тест"));
        mvc.perform(get("/api/invoices/summary").param("clientId", clientId).header("Authorization", auth))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.total").value(4000))
                .andExpect(jsonPath("$.due").value(3000));
        mvc.perform(get("/api/invoices/summary").param("clientId", clientId).param("dueOnly", "true").header("Authorization", auth))
                .andExpect(jsonPath("$.count").value(2));

        mvc.perform(get("/api/clients/cities").header("Authorization", auth))
                .andExpect(jsonPath("$[?(@.city == 'Талгар-тест')].clients").value(contains(1)));
        mvc.perform(get("/api/clients").param("city", "талгар-тест").header("Authorization", auth))
                .andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/reports/sales").param("city", "Талгар-тест").header("Authorization", auth))
                .andExpect(jsonPath("$.invoiceCount").value(2))
                .andExpect(jsonPath("$.total").value(4000));
        String today = LocalDate.now(ZoneId.of("Asia/Almaty")).toString();
        mvc.perform(get("/api/reports/dashboard").param("from", today).param("to", today).header("Authorization", auth))
                .andExpect(jsonPath("$.topClients[?(@.name == 'ип.Сауле 8 701 222 33 44')].id").value(contains(Integer.parseInt(clientId))));
    }

    @Test
    void productStoresPackSize() throws Exception {
        String auth = login();
        mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Шпаклёвка 2,5кг\",\"price\":1200,\"packAmount\":2.5,\"packUnit\":\"KG\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.packAmount").value(2.5))
                .andExpect(jsonPath("$.packUnit").value("KG"));
        mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Сабын 5л\",\"price\":900,\"packAmount\":5,\"packUnit\":\"L\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.packUnit").value("L"));
        mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Бір нәрсе\",\"price\":100,\"packAmount\":0,\"packUnit\":\"KG\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.packAmount").exists());
        mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Бірліксіз\",\"price\":100,\"packAmount\":3}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + "А".repeat(256) + "\",\"price\":100}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.name").exists());
    }

    @Test
    void colourFamiliesBecomeOneProductWithVariants() throws Exception {
        String admin = login();
        String cat = extract(mvc.perform(post("/api/categories").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Эмаль-тест\"}")).andReturn().getResponse().getContentAsString(), "id");
        String[] names = {"СТАТУС ПФ - 115 БЕЛЫЙ 2.6кг", "* СТАТУС * ПФ - 115 КРАСНЫЙ 2.6кг", "СТАТУС ПФ-115 СИНИЙ 2,6кг"};
        String[] ids = new String[3];
        for (int i = 0; i < 3; i++) {
            ids[i] = extract(mvc.perform(post("/api/products").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"categoryId\":" + cat + ",\"name\":\"" + names[i] + "\",\"price\":2700,\"packAmount\":2.6,\"packUnit\":\"KG\"}"))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        }
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Түс клиенті\"}")).andReturn().getResponse().getContentAsString(), "id");
        String inv = extract(mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productId\":" + ids[1] + ",\"price\":2700,\"quantity\":2}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");

        // Suggested as one family with the colours split off
        mvc.perform(get("/api/products/grouping").header("Authorization", admin))
                .andExpect(jsonPath("$[?(@.name == 'СТАТУС ПФ-115 2,6 кг')].members.length()").value(contains(3)));

        String body = "{\"name\":\"СТАТУС ПФ-115 эмаль 2,6 кг\",\"members\":[{\"productId\":" + ids[0] + ",\"variantName\":\"Ақ\"},"
                + "{\"productId\":" + ids[1] + ",\"variantName\":\"Қызыл\"},{\"productId\":" + ids[2] + ",\"variantName\":\"Көк\"}]}";
        createUser(admin, "grouper1", "MANAGER");
        mvc.perform(post("/api/products/group").header("Authorization", login("grouper1", "secret-123"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/products/group").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.product.id").value(Integer.parseInt(ids[0])))
                .andExpect(jsonPath("$.product.variants.length()").value(3))
                .andExpect(jsonPath("$.removedProducts").value(2))
                .andExpect(jsonPath("$.movedLines").value(1));
        mvc.perform(get("/api/products/" + ids[1]).header("Authorization", admin)).andExpect(status().isNotFound());

        // The old invoice line now points to the red colour; its saved name is unchanged
        String red = extract(mvc.perform(get("/api/invoices/" + inv).header("Authorization", admin))
                .andExpect(jsonPath("$.lines[0].productId").value(Integer.parseInt(ids[0])))
                .andExpect(jsonPath("$.lines[0].productName").value("* СТАТУС * ПФ - 115 КРАСНЫЙ 2.6кг"))
                .andReturn().getResponse().getContentAsString(), "variantId");

        // Picker: word by word across product and colour
        mvc.perform(get("/api/products/options").param("q", "статус қыз").header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].label").value("СТАТУС ПФ-115 эмаль 2,6 кг — Қызыл"))
                .andExpect(jsonPath("$[0].variantId").value(Integer.parseInt(red)));

        // A product with colours needs one on new lines
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productId\":" + ids[0] + ",\"price\":2700,\"quantity\":1}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productId\":" + ids[0] + ",\"variantId\":" + red
                                + ",\"price\":2700,\"quantity\":1}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].productName").value("СТАТУС ПФ-115 эмаль 2,6 кг — Қызыл"));

        // The client's usual colour comes first in their picker, and they lead the recent clients
        mvc.perform(get("/api/products/options").param("q", "статус").param("clientId", clientId)
                        .header("Authorization", admin))
                .andExpect(jsonPath("$[0].variantId").value(Integer.parseInt(red)))
                .andExpect(jsonPath("$[0].timesBought").value(2));
        mvc.perform(get("/api/clients/recent").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(Integer.parseInt(clientId)));

        // Spelling duplicates merge into one product without colours
        String d1 = extract(mvc.perform(post("/api/products").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"categoryId\":" + cat + ",\"name\":\"* СНЕЖОК * ФАСАДНАЯ 14кг\",\"price\":9000}")).andReturn().getResponse().getContentAsString(), "id");
        String d2 = extract(mvc.perform(post("/api/products").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"categoryId\":" + cat + ",\"name\":\"СНЕЖОК ФАСАДНАЯ 14кг\",\"price\":9000}")).andReturn().getResponse().getContentAsString(), "id");
        mvc.perform(get("/api/products/grouping").header("Authorization", admin))
                .andExpect(jsonPath("$[?(@.name == 'СНЕЖОК ФАСАДНАЯ')].duplicates").value(contains(true)));
        mvc.perform(post("/api/products/group").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"СНЕЖОК фасадная 14 кг\",\"members\":[{\"productId\":" + d1 + ",\"variantName\":\"\"},{\"productId\":" + d2 + ",\"variantName\":\"\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.product.variants.length()").value(0))
                .andExpect(jsonPath("$.removedProducts").value(1));

        // Sales report groups colours under their product
        mvc.perform(get("/api/reports/sales").param("clientId", clientId).header("Authorization", admin))
                .andExpect(jsonPath("$.rows[*].groupName").value(everyItem(is("СТАТУС ПФ-115 эмаль 2,6 кг"))));
    }

    @Test
    void linesKeepTheOrderChosenInTheEditor() throws Exception {
        String auth = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"ип.Ретті\"}")).andReturn().getResponse().getContentAsString(), "id");
        String[] ids = new String[3];
        String[] names = {"Ретті А", "Ретті Б", "Ретті В"};
        for (int i = 0; i < 3; i++) {
            ids[i] = extract(mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"" + names[i] + "\",\"price\":100}")).andReturn().getResponse().getContentAsString(), "id");
        }
        // Entered А, Б, В, then dragged В to the top: the editor numbers them 2, 3, 1
        String inv = mvc.perform(post("/api/invoices").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":["
                                + "{\"productId\":" + ids[0] + ",\"price\":100,\"quantity\":1,\"sortOrder\":2},"
                                + "{\"productId\":" + ids[1] + ",\"price\":100,\"quantity\":1,\"sortOrder\":3},"
                                + "{\"productId\":" + ids[2] + ",\"price\":100,\"quantity\":1,\"sortOrder\":1}]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String invId = extract(inv, "id");
        mvc.perform(get("/api/invoices/" + invId).header("Authorization", auth))
                .andExpect(jsonPath("$.lines[*].productName").value(contains("Ретті В", "Ретті А", "Ретті Б")));

        // Reordered again on an existing invoice: Б first
        mvc.perform(put("/api/invoices/" + invId).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":["
                                + "{\"productId\":" + ids[1] + ",\"price\":100,\"quantity\":1,\"sortOrder\":1},"
                                + "{\"productId\":" + ids[2] + ",\"price\":100,\"quantity\":1,\"sortOrder\":2},"
                                + "{\"productId\":" + ids[0] + ",\"price\":100,\"quantity\":1,\"sortOrder\":3}]}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/invoices/" + invId).header("Authorization", auth))
                .andExpect(jsonPath("$.lines[*].productName").value(contains("Ретті Б", "Ретті В", "Ретті А")));
    }

    @Test
    void textsComeFromMessagesProperties() throws Exception {
        String auth = login();
        // Validation annotation: message = "{validation.name.required}"
        mvc.perform(post("/api/categories").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Деректер қате толтырылған"))
                .andExpect(jsonPath("$.fields.name").value("Атауын енгізіңіз"));
        // Not found
        mvc.perform(get("/api/clients/999999999").header("Authorization", auth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Клиент табылмады"));
        // A text with an argument: the line number
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"ип.Мәтін\"}")).andReturn().getResponse().getContentAsString(), "id");
        mvc.perform(post("/api/invoices").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"price\":100,\"quantity\":1}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("1-жолда тауар таңдалмаған"));
        // Labels of units and payment methods
        mvc.perform(get("/api/invoices/units").header("Authorization", auth))
                .andExpect(jsonPath("$[?(@.value == 'PACK')].label").value(hasItem("орам")));
    }

    @Test
    void dashboardCountsLinesWithoutCategory() throws Exception {
        String auth = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"ип.Санатсыз\"}")).andReturn().getResponse().getContentAsString(), "id");
        String productId = extract(mvc.perform(post("/api/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Санатсыз тауар\",\"price\":500}")).andReturn().getResponse().getContentAsString(), "id");
        mvc.perform(post("/api/invoices").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productId\":" + productId + ",\"price\":500,\"quantity\":2}]}"))
                .andExpect(status().isCreated());
        // Once returned 500 on PostgreSQL (the category name and its fallback grouped as two expressions)
        String today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Almaty")).toString();
        mvc.perform(get("/api/reports/dashboard").param("from", today).param("to", today).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[?(@.name == 'Санатсыз')].revenue").value(hasItem(greaterThanOrEqualTo(1000.0))));
    }
    @Test
    void loginsAreAudited() throws Exception {
        String admin = login();
        String id = createUser(admin, "logger1", "MANAGER");
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"logger1\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isUnauthorized());
        login("LOGGER1", "secret-123");
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"my-password-typed-here\",\"password\":\"x\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/audit").param("entityType", "USER").param("entityId", id).header("Authorization", admin))
                .andExpect(jsonPath("$.items[0].action").value("LOGIN"))
                .andExpect(jsonPath("$.items[0].username").value("logger1"))
                .andExpect(jsonPath("$.items[0].ip").value("127.0.0.1"))
                .andExpect(jsonPath("$.items[1].action").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.items[1].changes.reason.new").value("BAD_PASSWORD"))
                .andExpect(jsonPath("$.items[2].action").value("CREATE"));
        // What was typed as an unknown login is not kept: it may be someone's password
        mvc.perform(get("/api/audit").param("action", "LOGIN_FAILED").header("Authorization", admin))
                .andExpect(jsonPath("$.items[0].username").doesNotExist())
                .andExpect(jsonPath("$.items[0].changes.reason.new").value("UNKNOWN_USER"));
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject(
                "select count(*) from audit_log where changes::text like '%my-password%' or entity_label like '%my-password%'",
                java.util.Map.of(), Integer.class));
    }

    @Test
    void temporaryPasswordMustBeReplaced() throws Exception {
        String admin = login();
        mvc.perform(post("/api/users").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"newbie1\",\"password\":\"temporary-1\",\"role\":\"MANAGER\",\"active\":true}"))
                .andExpect(status().isCreated());
        String temp = "Bearer " + loginCookie("newbie1", "temporary-1");

        // Only the password form works until then
        mvc.perform(get("/api/auth/me").header("Authorization", temp))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(true));
        mvc.perform(get("/api/clients").header("Authorization", temp))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));

        mvc.perform(post("/api/auth/password").header("Authorization", temp).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"nope-nope-1\",\"newPassword\":\"Жаңа-құпия-77\"}"))
                .andExpect(status().isBadRequest());
        for (String weak : new String[] {"short-1", "onlyletters", "newbie1-pass-2", "password123", "1111111111"}) {
            mvc.perform(post("/api/auth/password").header("Authorization", temp).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"currentPassword\":\"temporary-1\",\"newPassword\":\"" + weak + "\"}"))
                    .andExpect(status().isBadRequest());
        }
        String setCookie = mvc.perform(post("/api/auth/password").header("Authorization", temp).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"temporary-1\",\"newPassword\":\"Жаңа-құпия-77\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.mustChangePassword").value(false))
                .andReturn().getResponse().getHeader("Set-Cookie");

        // The old token is revoked; the one issued with the change works
        mvc.perform(get("/api/auth/me").header("Authorization", temp)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/clients").header("Authorization", "Bearer " + cookieValue(setCookie))).andExpect(status().isOk());
        login("newbie1", "Жаңа-құпия-77");
    }

    @Test
    void sessionsCanBeRevoked() throws Exception {
        String admin = login();
        String id = createUser(admin, "phone1", "MANAGER");
        String first = login("phone1", "secret-123");
        String second = login("phone1", "secret-123");

        // An admin ends every session of the user
        mvc.perform(post("/api/users/" + id + "/sign-out").header("Authorization", admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/clients").header("Authorization", first)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/clients").header("Authorization", second)).andExpect(status().isUnauthorized());

        // The user does it themselves
        String third = login("phone1", "secret-123");
        String fourth = login("phone1", "secret-123");
        mvc.perform(post("/api/users/" + id + "/sign-out").header("Authorization", third)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout-all").header("Authorization", third)).andExpect(status().isNoContent());
        mvc.perform(get("/api/clients").header("Authorization", fourth)).andExpect(status().isUnauthorized());

        // A password reset by an admin ends them too, and is temporary
        String fifth = login("phone1", "secret-123");
        mvc.perform(put("/api/users/" + id).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"phone1\",\"role\":\"MANAGER\",\"active\":true,\"password\":\"reset-pass-42\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true));
        mvc.perform(get("/api/clients").header("Authorization", fifth)).andExpect(status().isUnauthorized());

        mvc.perform(get("/api/audit").param("entityType", "USER").param("entityId", id).param("action", "LOGOUT_ALL")
                        .header("Authorization", admin))
                .andExpect(jsonPath("$.items[*].username").value(contains("phone1", "admin")));

        // Admins change their own password with the current one, not through the user form
        String me = mvc.perform(get("/api/auth/me").header("Authorization", admin)).andReturn().getResponse().getContentAsString();
        mvc.perform(put("/api/users/" + extract(me, "id")).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"role\":\"ADMIN\",\"active\":true,\"password\":\"another-pass-9\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void apiDocsAreForAdmins() throws Exception {
        String admin = login();
        createUser(admin, "reader1", "MANAGER");
        mvc.perform(get("/api/docs").header("Authorization", login("reader1", "secret-123"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/docs").header("Authorization", admin)).andExpect(status().isOk());
    }
    @Test
    void reconciliationStatementMatchesTheDebt() throws Exception {
        String admin = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Акт клиенті\",\"openingDebt\":5000}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        String invId = extract(createInvoice(admin, clientId, 1000, 2), "id");
        mvc.perform(post("/api/invoices/" + invId + "/payments").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":500,\"method\":\"CASH\"}"))
                .andExpect(status().isCreated());
        // An invoice from before payments were tracked is settled as issued: it shows, but leaves the balance alone
        String legacyId = extract(createInvoice(admin, clientId, 700, 1), "id");
        jdbc.update("update invoice set legacy_paid = true where id = :id", java.util.Map.of("id", Long.parseLong(legacyId)));

        String today = LocalDate.now(ZoneId.of("Asia/Almaty")).toString();
        mvc.perform(get("/api/clients/" + clientId + "/reconciliation").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value(today.substring(0, 4) + "-01-01"))
                .andExpect(jsonPath("$.to").value(today))
                .andExpect(jsonPath("$.opening").value(5000))
                .andExpect(jsonPath("$.entries.length()").value(3))
                .andExpect(jsonPath("$.entries[0].kind").value("INVOICE"))
                .andExpect(jsonPath("$.entries[0].debit").value(2000))
                .andExpect(jsonPath("$.entries[0].credit").value(0))
                .andExpect(jsonPath("$.entries[1].legacyPaid").value(true))
                .andExpect(jsonPath("$.entries[1].debit").value(700))
                .andExpect(jsonPath("$.entries[1].credit").value(700))
                .andExpect(jsonPath("$.entries[2].kind").value("PAYMENT"))
                .andExpect(jsonPath("$.entries[2].method").value("CASH"))
                .andExpect(jsonPath("$.entries[2].credit").value(500))
                .andExpect(jsonPath("$.debit").value(2700))
                .andExpect(jsonPath("$.credit").value(1200))
                .andExpect(jsonPath("$.closing").value(6500))
                .andExpect(jsonPath("$.client.debt").value(6500));

        // A later period starts from that balance and has no movements
        String tomorrow = LocalDate.now(ZoneId.of("Asia/Almaty")).plusDays(1).toString();
        mvc.perform(get("/api/clients/" + clientId + "/reconciliation").param("from", tomorrow).param("to", tomorrow)
                        .header("Authorization", admin))
                .andExpect(jsonPath("$.opening").value(6500))
                .andExpect(jsonPath("$.entries.length()").value(0))
                .andExpect(jsonPath("$.closing").value(6500));
        mvc.perform(get("/api/clients/" + clientId + "/reconciliation").param("from", tomorrow).param("to", today)
                        .header("Authorization", admin))
                .andExpect(status().isBadRequest());
    }
    /** All the text a workbook holds (shared strings and inline values), to check what an export contains. */
    private static String xlsxText(byte[] xlsx) throws Exception {
        // Read through the central directory, as Excel does (the entries are streamed with data descriptors)
        var file = java.nio.file.Files.createTempFile("export", ".xlsx");
        try {
            java.nio.file.Files.write(file, xlsx);
            StringBuilder sb = new StringBuilder();
            try (var zip = new java.util.zip.ZipFile(file.toFile())) {
                for (var e : java.util.Collections.list(zip.entries())) {
                    if (e.getName().endsWith(".xml")) {
                        sb.append(new String(zip.getInputStream(e).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            }
            // Text is stored as numeric character references (&#x416;…)
            return java.util.regex.Pattern.compile("&#x([0-9a-fA-F]+);").matcher(sb)
                    .replaceAll(m -> new String(Character.toChars(Integer.parseInt(m.group(1), 16))));
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    void listsAndReportsExportToExcel() throws Exception {
        String admin = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Экспорт клиенті\",\"phone\":\"87011234567\",\"openingDebt\":300}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        String number = extract(mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Экспорт бояуы\",\"price\":1500,\"quantity\":4}]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "number");
        createUser(admin, "exporter1", "MANAGER");
        String manager = login("exporter1", "secret-123");

        var res = mvc.perform(get("/api/export/invoices").param("clientId", clientId).header("Authorization", manager))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertTrue(res.getHeader("Content-Disposition").contains("attachment"));
        org.junit.jupiter.api.Assertions.assertTrue(res.getHeader("Content-Disposition").contains(".xlsx"));
        String invoices = xlsxText(res.getContentAsByteArray());
        org.junit.jupiter.api.Assertions.assertTrue(invoices.contains("Экспорт клиенті"), "client name");
        org.junit.jupiter.api.Assertions.assertTrue(invoices.contains("t=\"n\"><v>" + number + "</v>"), "invoice number as a number");
        org.junit.jupiter.api.Assertions.assertTrue(invoices.contains("<v>6000.00</v>"), "total as a number");
        org.junit.jupiter.api.Assertions.assertTrue(invoices.contains("Төленбеді"), "status label");

        String debtors = xlsxText(mvc.perform(get("/api/export/debtors").header("Authorization", manager))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        org.junit.jupiter.api.Assertions.assertTrue(debtors.contains("Экспорт клиенті") && debtors.contains("<v>6300.00</v>"), "debtor and debt");

        String sales = xlsxText(mvc.perform(get("/api/export/sales").param("clientId", clientId).header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        org.junit.jupiter.api.Assertions.assertTrue(sales.contains("Экспорт бояуы"), "sold product");

        String act = xlsxText(mvc.perform(get("/api/export/clients/" + clientId + "/reconciliation").header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        org.junit.jupiter.api.Assertions.assertTrue(act.contains("Жүкқұжат № " + number), "invoice line without digit grouping");
        org.junit.jupiter.api.Assertions.assertTrue(act.contains("<v>6300.00</v>"), "closing balance");

        mvc.perform(get("/api/export/prices").header("Authorization", admin)).andExpect(status().isOk());
        mvc.perform(get("/api/export/debtors")).andExpect(status().isUnauthorized());
    }
    @Test
    void amountsInPaymentErrorsAreReadable() throws Exception {
        String admin = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Төлем қатесі\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        String invId = extract(createInvoice(admin, clientId, 1000, 10), "id");
        mvc.perform(post("/api/invoices/" + invId + "/payments").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":4000,\"method\":\"CASH\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/invoices/" + invId + "/payments").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":7000,\"method\":\"CASH\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("6 000")));
        mvc.perform(put("/api/invoices/" + invId).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Тауар\",\"price\":1000,\"quantity\":3}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("4 000 ₸")))
                .andExpect(jsonPath("$.message").value(not(containsString("4000.00"))));
    }
    /** A token belongs to one account for good: whoever later gets the same login must not be reachable with it. */
    @Test
    void tokensDoNotPassToANewAccountWithTheSameLogin() throws Exception {
        String admin = login();
        // Removed, and the login given to a new admin
        String id = createUser(admin, "shift1", "MANAGER");
        String old = login("shift1", "secret-123");
        mvc.perform(delete("/api/users/" + id).header("Authorization", admin)).andExpect(status().isNoContent());
        createUser(admin, "shift1", "ADMIN");
        mvc.perform(get("/api/users").header("Authorization", old)).andExpect(status().isUnauthorized());

        // Renamed, and the old login given to a new admin: the token stays with the renamed manager
        String id2 = createUser(admin, "shift2", "MANAGER");
        String token = login("shift2", "secret-123");
        mvc.perform(put("/api/users/" + id2).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"shift2-renamed\",\"role\":\"MANAGER\",\"active\":true}")).andExpect(status().isOk());
        createUser(admin, "shift2", "ADMIN");
        mvc.perform(get("/api/users").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/me").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value("shift2-renamed"));
    }

    @Test
    void anInvoiceHasALimitedNumberOfLines() throws Exception {
        String admin = login();
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Көп жол\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        String line = "{\"productName\":\"Т\",\"price\":1,\"quantity\":1}";
        String tooMany = "{\"clientId\":" + clientId + ",\"lines\":[" + String.join(",", java.util.Collections.nCopies(1001, line)) + "]}";
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(tooMany))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.lines").exists());
    }
    private int tryLogin(String username, String password, String ip) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")
                        .with(r -> { r.setRemoteAddr(ip); return r; }))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void guessingLocksOnlyWhereItComesFrom() throws Exception {
        createUser(login(), "target1", "MANAGER");
        java.util.List<Integer> known = new java.util.ArrayList<>(), unknown = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            known.add(tryLogin("target1", "wrong-" + i, "10.1.0.1"));
            unknown.add(tryLogin("no-such-login", "wrong-" + i, "10.1.0.2"));
        }
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(401, 401, 401, 401, 401, 429, 429), known);
        org.junit.jupiter.api.Assertions.assertEquals(known, unknown, "a login that does not exist must look the same");
        // Spelling variants are the same login
        org.junit.jupiter.api.Assertions.assertEquals(429, tryLogin(" TARGET1 ", "secret-123", "10.1.0.1"));
        // The user, elsewhere, is not affected
        org.junit.jupiter.api.Assertions.assertEquals(200, tryLogin("target1", "secret-123", "10.1.0.3"));
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject(
                "select count(*) from login_attempt where login_key like '%target1%' or login_key like '%no-such%'",
                java.util.Map.of(), Integer.class), "what was typed is not stored");
    }

    @Test
    void guessingSpreadOverManyIpsSparesTheUsersOwn() throws Exception {
        createUser(login(), "target2", "MANAGER");
        org.junit.jupiter.api.Assertions.assertEquals(200, tryLogin("target2", "secret-123", "10.2.0.1"));
        for (int i = 0; i < 50; i++) tryLogin("target2", "wrong", "10.2.1." + (i / 5));
        org.junit.jupiter.api.Assertions.assertEquals(429, tryLogin("target2", "wrong", "10.2.2.1"), "a fresh IP is refused");
        org.junit.jupiter.api.Assertions.assertEquals(200, tryLogin("target2", "secret-123", "10.2.0.1"), "a known one is not");
    }

    @Test
    void oneIpCannotTryManyLogins() throws Exception {
        int allowed = 0;
        for (int i = 0; i < 25; i++) if (tryLogin("spray-" + i, "Password123", "10.3.0.1") == 401) allowed++;
        org.junit.jupiter.api.Assertions.assertEquals(20, allowed);
    }

    @Test
    void parallelGuessesCannotExceedTheLimit() throws Exception {
        createUser(login(), "target3", "MANAGER");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(12)) {
            var tasks = java.util.stream.IntStream.range(0, 24)
                    .<java.util.concurrent.Callable<Integer>>mapToObj(i -> () -> tryLogin("target3", "wrong-" + i, "10.4.0.1")).toList();
            int checked = 0;
            for (var f : pool.invokeAll(tasks)) if (f.get() == 401) checked++;
            org.junit.jupiter.api.Assertions.assertEquals(5, checked);
        }
    }

    @Test
    void successClearsTheCount() throws Exception {
        createUser(login(), "target4", "MANAGER");
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 4; i++) org.junit.jupiter.api.Assertions.assertEquals(401, tryLogin("target4", "wrong", "10.5.0.1"));
            org.junit.jupiter.api.Assertions.assertEquals(200, tryLogin("target4", "secret-123", "10.5.0.1"));
        }
    }

    @Test
    void signingOutEndsTheSessionItself() throws Exception {
        createUser(login(), "leaver1", "MANAGER");
        String one = loginCookie("leaver1", "secret-123");
        String other = loginCookie("leaver1", "secret-123");
        mvc.perform(post("/api/auth/logout").cookie(new jakarta.servlet.http.Cookie("korkem_token", one))).andExpect(status().isNoContent());
        mvc.perform(get("/api/clients").header("Authorization", "Bearer " + one)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/clients").header("Authorization", "Bearer " + other)).andExpect(status().isOk());
        // Nothing to end is fine too
        mvc.perform(post("/api/auth/logout").cookie(new jakarta.servlet.http.Cookie("korkem_token", one))).andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/logout").cookie(new jakarta.servlet.http.Cookie("korkem_token", "garbage"))).andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer не токен")).andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/logout")).andExpect(status().isNoContent());
    }

    @Test
    void exportsAreAudited() throws Exception {
        String admin = login();
        createUser(admin, "taker1", "MANAGER");
        String manager = login("taker1", "secret-123");
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Экспорт аудиті\",\"openingDebt\":10}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        for (String path : new String[] {"invoices", "debtors", "prices", "sales", "clients/" + clientId + "/reconciliation"}) {
            mvc.perform(get("/api/export/" + path).header("Authorization", manager)).andExpect(status().isOk());
        }
        mvc.perform(get("/api/audit").param("action", "EXPORT").param("username", "taker1").header("Authorization", admin))
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items[0].entityType").value("CLIENT"))
                .andExpect(jsonPath("$.items[0].entityId").value(Integer.parseInt(clientId)))
                .andExpect(jsonPath("$.items[*].changes.rows.new").value(hasSize(5)));
    }
    /** Inputs the server used to choke on (500 or a database error): each is now a plain "invalid" 400. */
    @Test
    void outOfRangeInputIsRefusedPolitely() throws Exception {
        String admin = login();
        for (String path : new String[] {"/api/invoices?page=-1", "/api/clients?page=-5", "/api/products?page=-1",
                "/api/categories?page=-1", "/api/audit?page=-1"}) {
            mvc.perform(get(path).header("Authorization", admin)).andExpect(status().isOk());
        }
        mvc.perform(get("/api/reports/dashboard").param("from", "0001-01-01").param("to", "9999-12-31")
                .header("Authorization", admin)).andExpect(status().isBadRequest());
        String clientId = extract(mvc.perform(post("/api/clients").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Шекті сандар\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "id");
        for (String line : new String[] {"\"price\":1e30,\"quantity\":1", "\"price\":1,\"quantity\":1e-30",
                "\"price\":1.001,\"quantity\":1", "\"price\":1,\"quantity\":1.0001"}) {
            mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Т\"," + line + "}]}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/invoices").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":" + clientId + ",\"lines\":[{\"productName\":\"Т\",\"price\":2700.5,\"quantity\":2.5}]}"))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/clients/" + clientId).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Шекті сандар\",\"openingDebt\":1e20}")).andExpect(status().isBadRequest());
    }

    /** bcrypt reads at most 72 bytes; Kazakh letters take two each, so a 40-letter password is already too long. */
    @Test
    void passwordsLongerThanBcryptReadsAreRefused() throws Exception {
        String admin = login();
        String tooLong = "Құпиясөзім-өте-ұзын-болсын-деп-ойладым-2026"; // 76 bytes
        mvc.perform(post("/api/users").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"long1\",\"password\":\"" + tooLong + "\",\"role\":\"MANAGER\",\"active\":true}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(containsString("72")));
        createUser(admin, "long2", "MANAGER");
        String token = login("long2", "secret-123");
        mvc.perform(post("/api/auth/password").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"secret-123\",\"newPassword\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest());
        org.junit.jupiter.api.Assertions.assertEquals(401, tryLogin("long2", tooLong, "10.6.0.1"));
    }

    @Test
    void noOtherSiteMayCallTheApi() throws Exception {
        for (String origin : new String[] {"http://localhost:5173", "https://evil.example"}) {
            mvc.perform(options("/api/clients").header("Origin", origin).header("Access-Control-Request-Method", "GET"))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        }
    }
}
