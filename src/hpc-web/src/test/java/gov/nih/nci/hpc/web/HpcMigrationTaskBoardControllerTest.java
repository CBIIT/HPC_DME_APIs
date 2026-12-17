package gov.nih.nci.hpc.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import gov.nih.nci.hpc.dto.security.HpcUserDTO;
import gov.nih.nci.hpc.web.controller.HpcMigrationTaskBoardController;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HpcMigrationTaskBoardControllerTest {
    private static final String TASK = """
            {"taskId":"bulk","type":"COLLECTION","status":"IN_PROGRESS","active":true,"percentComplete":25,
             "created":"2026-01-02T03:04:00Z","alignArchivePath":false,"path":"/dme/project",
             "sourceConfigurationId":"from-config","sourceBucket":"dme-cloudian","sourceStorageClass":"GLACIER_IR",
             "sourceObjectId":"/dme/bulk","sourcePosixPath":"/mnt/archive",
             "targetConfigurationId":"unresolved-config"}
            """;
    private static final String MOVE = """
            {"taskId":"move","type":"DATA_OBJECT","typeLabel":"Move / Rename","result":"COMPLETED",
             "active":false,"path":"/collection/renamed.txt","size":42,"alignArchivePath":true,
             "created":"2026-01-03T05:06:00Z","completed":"2026-01-04T07:08:00Z"}
            """;

    private static final String FAILED = """
            {"taskId":"failed","type":"COLLECTION","result":"FAILED","active":false,"alignArchivePath":false}
            """;

    private static final String SINGLE_FAILED = """
            {"taskId":"single","type":"DATA_OBJECT","result":"FAILED","active":false}
            """;

    private volatile String lastQuery;
    private volatile String lastRetry;

    @Test
    void exportsTaskWorkbookAndRedirectsWithoutSendingPartialFilesOnFailure() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/tasks", this::serveExportTask);
        api.start();
        try {
            var controller = new HpcMigrationTaskBoardController();
            ReflectionTestUtils.setField(controller, "migrationTasksURL",
                    "http://127.0.0.1:" + api.getAddress().getPort() + "/tasks");
            var resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            var engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var views = new ThymeleafViewResolver();
            views.setTemplateEngine(engine);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setViewResolvers(views).build();
            var session = new MockHttpSession();
            var user = new HpcUserDTO();
            user.setUserId("owner");
            user.setUserRole("USER");
            session.setAttribute("hpcUser", user);
            session.setAttribute("hpcUserToken", "fixture");

            var download = mvc.perform(get("/migrationtask/export").session(session)
                    .param("taskId", "export").param("scope", "all")
                    .param("boardPage", "3").param("pageSize", "500").param("summaryFilter", "failed"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse();
            assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    download.getContentType());
            assertEquals("attachment; filename=\"migration-task-export.xlsx\"",
                    download.getHeader("Content-Disposition"));
            assertEquals("no-store", download.getHeader("Cache-Control"));
            byte[] workbook = download.getContentAsByteArray();
            assertTrue(workbook.length > 4);
            assertEquals('P', (char) workbook[0]);
            assertEquals('K', (char) workbook[1]);
            assertTrue(lastQuery.contains("page=1&pageSize=2000&scope=mine"), lastQuery);

            mvc.perform(get("/migrationtask/export").session(session)
                    .param("taskId", "missing").param("boardPage", "3").param("pageSize", "500"))
                    .andExpect(status().isFound())
                    .andExpect(flash().attribute("exportError", "Migration task not found."));

            var failedExport = mvc.perform(get("/migrationtask/export").session(session)
                    .param("taskId", "failure").param("boardPage", "3").param("pageSize", "500"))
                    .andExpect(status().isFound())
                    .andExpect(flash().attribute("exportError",
                            "Migration task export is temporarily unavailable."))
                    .andReturn().getResponse();
            assertEquals(0, failedExport.getContentAsByteArray().length);

            mvc.perform(get("/migrationtask/export").param("taskId", "export"))
                    .andExpect(status().isFound())
                    .andExpect(redirectedUrl("/"));

            mvc.perform(get("/migrationtask/export").session(session).param("taskId", ""))
                    .andExpect(status().isFound())
                    .andExpect(flash().attribute("exportError", "Invalid migration task ID."));
        } finally {
            api.stop(0);
        }
    }

    @Test
    void retriesFailedItemsOrFullMigrationForAdmins() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/tasks", this::serveTask);
        api.createContext("/collection/migrate", this::serveRetry);
        api.createContext("/dataObject/migrate", this::serveRetry);
        api.start();
        try {
            var controller = new HpcMigrationTaskBoardController();
            String base = "http://127.0.0.1:" + api.getAddress().getPort();
            ReflectionTestUtils.setField(controller, "migrationTasksURL", base + "/tasks");
            ReflectionTestUtils.setField(controller, "serverURL", base);
            var resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            var engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var views = new ThymeleafViewResolver();
            views.setTemplateEngine(engine);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setViewResolvers(views).build();
            var session = new MockHttpSession();
            var admin = new HpcUserDTO();
            admin.setUserId("admin");
            admin.setUserRole("SYSTEM_ADMIN");
            session.setAttribute("hpcUser", admin);
            session.setAttribute("hpcUserToken", "fixture");

            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION").param("csrfToken", "attacker"))
                    .andExpect(status().isForbidden());
            assertNull(lastRetry);

            var detailPage = mvc.perform(get("/migrationtask?taskId=failed&scope=mine").session(session))
                    .andExpect(content().string(containsString("fa fa-repeat")))
                    .andExpect(content().string(containsString("fa fa-refresh")))
                    .andExpect(content().string(not(containsString("action=displayOnly"))))
                    .andExpect(content().string(not(containsString("items migrated successfully"))))
                    .andReturn().getResponse().getContentAsString();
            String csrfToken = (String) session.getAttribute("migrationRetryCsrfToken");
            assertEquals(2, detailPage.split("name=\"csrfToken\" value=\"" + csrfToken + "\"", -1).length - 1);

            var otherSession = new MockHttpSession();
            otherSession.setAttribute("hpcUser", admin);
            otherSession.setAttribute("hpcUserToken", "fixture");
            mvc.perform(get("/migrationtask?taskId=failed&scope=mine").session(otherSession))
                    .andExpect(status().isOk());
            String otherToken = (String) otherSession.getAttribute("migrationRetryCsrfToken");
            assertNotEquals(csrfToken, otherToken);
            for (String invalidToken : new String[] {"", "attacker", otherToken}) {
                mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                        .param("type", "COLLECTION").param("csrfToken", invalidToken))
                        .andExpect(status().isForbidden());
            }
            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION"))
                    .andExpect(status().isForbidden());
            assertNull(lastRetry);
            mvc.perform(get("/migrationtask?taskId=single&scope=mine").session(session))
                    .andExpect(content().string(containsString("fa fa-repeat")))
                    .andExpect(content().string(containsString("fa fa-refresh")));
            mvc.perform(get("/migrationtask?taskId=move&scope=mine").session(session))
                    .andExpect(content().string(not(containsString("fa fa-refresh"))));
            mvc.perform(get("/migrationtask?taskId=failed-move&scope=mine").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("<dt>Move/Rename</dt><dd>Yes</dd>")))
                    .andExpect(content().string(not(containsString("fa fa-repeat"))))
                    .andExpect(content().string(not(containsString("fa fa-refresh"))));

            var result = mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION").param("failedItemsOnly", "true").param("scope", "mine")
                    .param("csrfToken", csrfToken)
                    .param("boardPage", "2"))
                    .andExpect(redirectedUrl("/migrationtask?scope=mine&boardPage=2&pageSize=200&taskId=failed"))
                    .andExpect(flash().attribute("retryTaskId", "new-task"))
                    .andReturn();
            assertEquals("POST /collection/migrate/failed/retry?failedItemsOnly=true", lastRetry);
            mvc.perform(get("/migrationtask?taskId=failed&scope=mine&boardPage=2").session(session)
                    .flashAttrs(result.getFlashMap()))
                    .andExpect(content().string(containsString("Retry failed items migration request successful.")))
                    .andExpect(content().string(containsString(
                            "href=\"/migrationtask?taskId=new-task&amp;scope=mine&amp;boardPage=2&amp;pageSize=200\"")));

            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION").param("failedItemsOnly", "false").param("scope", "mine")
                    .param("csrfToken", csrfToken))
                    .andExpect(flash().attribute("retryFailedItemsOnly", false));
            assertEquals("POST /collection/migrate/failed/retry?failedItemsOnly=false", lastRetry);

            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "single")
                    .param("type", "DATA_OBJECT").param("failedItemsOnly", "true").param("scope", "mine")
                    .param("csrfToken", csrfToken))
                    .andExpect(flash().attribute("retryTaskId", "new-task"))
                    .andExpect(flash().attribute("retryFailedItemsOnly", true));
            assertEquals("POST /dataObject/migrate/single/retry?null", lastRetry);

            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "done")
                    .param("type", "COLLECTION").param("scope", "mine").param("csrfToken", csrfToken))
                    .andExpect(flash().attribute("retryError",
                            "Retry migration request is not successful: Collection migration task already completed"));

            admin.setUserRole("USER");
            lastRetry = null;
            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION").param("scope", "mine").param("csrfToken", csrfToken))
                    .andExpect(flash().attribute("retryError", "Only system administrators can retry migration tasks."));
            assertEquals(null, lastRetry);
            mvc.perform(get("/migrationtask?taskId=failed&scope=mine").session(session))
                    .andExpect(content().string(not(containsString("fa fa-refresh"))));
        } finally {
            api.stop(0);
        }
    }

    private void serveRetry(HttpExchange exchange) throws IOException {
        try (exchange) {
            lastRetry = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + "?"
                    + exchange.getRequestURI().getRawQuery();
            boolean done = exchange.getRequestURI().getPath().contains("/done/");
            byte[] bytes = (done ? "{\"message\":\"Collection migration task already completed\"}"
                    : "{\"taskId\":\"new-task\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(done ? 400 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private void serveExportTask(HttpExchange exchange) throws IOException {
        try (exchange) {
            String query = exchange.getRequestURI().getRawQuery();
            lastQuery = query;
            if (!"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    || query == null || !query.contains("scope=mine")) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            String taskId = exchange.getRequestURI().getPath().substring("/tasks/".length());
            if ("missing".equals(taskId)) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if ("failure".equals(taskId) && query.contains("page=2")) {
                exchange.sendResponseHeaders(503, -1);
                return;
            }
            String body = "failure".equals(taskId) ? fullExportPage() : """
                    {"task":{"taskId":"export","type":"COLLECTION","result":"COMPLETED","active":false},
                    "files":[{"taskId":"file-1","path":"/one.txt","result":"FAILED","active":false,
                    "errorMessage":"transfer failed","size":42}],"page":1,"pageSize":2000,"totalCount":1,
                    "totalMigratedBytes":42}
                    """;
            writeJsonResponse(exchange, body);
        }
    }

    private static String fullExportPage() {
        StringBuilder json = new StringBuilder("{\"task\":{\"taskId\":\"failure\",\"type\":\"COLLECTION\","
                + "\"status\":\"IN_PROGRESS\",\"active\":true},\"files\":[");
        for (int i = 0; i < 2000; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"taskId\":\"file-").append(i)
                    .append("\",\"path\":\"/file-").append(i)
                    .append("\",\"status\":\"IN_PROGRESS\",\"active\":true}");
        }
        return json.append("],\"page\":1,\"pageSize\":2000,\"totalCount\":2001}").toString();
    }

    @Test
    void rendersTaskLinkDetailAndPagingInTheUsersScope() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/tasks", this::serveTask);
        api.start();
        try {
            var controller = new HpcMigrationTaskBoardController();
            ReflectionTestUtils.setField(controller, "migrationTasksURL",
                    "http://127.0.0.1:" + api.getAddress().getPort() + "/tasks");
            var resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            var engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var views = new ThymeleafViewResolver();
            views.setTemplateEngine(engine);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setViewResolvers(views).build();
            var session = new MockHttpSession();
            var user = new HpcUserDTO();
            user.setUserId("owner");
            user.setUserRole("USER");
            user.setFirstName("Test");
            user.setLastName("User");
            session.setAttribute("hpcUser", user);
            session.setAttribute("hpcUserToken", "fixture");

            mvc.perform(get("/dme/migrationtasks?page=2").contextPath("/dme").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString(
                            "/dme/migrationtask?taskId=bulk&amp;scope=mine&amp;boardPage=2&amp;pageSize=200")))
                    .andExpect(content().string(containsString(
                            "/dme/migrationtask?taskId=move&amp;scope=mine&amp;boardPage=2&amp;pageSize=200")))
                    .andExpect(content().string(matchesPattern("(?s).*<a href=\"/dme/collection\\?path=/dme/project"
                            + "&amp;action=displayOnly\" target=\"_blank\"\\s+rel=\"noopener\">/dme/project</a>.*")))
                    .andExpect(content().string(matchesPattern("(?s).*<a href=\"/dme/datafile\\?path=/collection/renamed\\.txt"
                            + "&amp;action=displayOnly\" target=\"_blank\"\\s+rel=\"noopener\">/collection/renamed\\.txt</a>.*")))
                    .andExpect(content().string(containsString(">Move/Rename</th>")))
                    .andExpect(content().string(matchesPattern("(?s).*<td>DATA_OBJECT</td>\\s*<td>Yes</td>.*")))
                    .andExpect(content().string(matchesPattern("(?s).*<td>COLLECTION</td>\\s*<td></td>.*")))
                    .andExpect(content().string(containsString("title=\"from-config\"")))
                    .andExpect(content().string(containsString(">dme-cloudian<")))
                    .andExpect(content().string(containsString(">(GLACIER_IR)<")))
                    .andExpect(content().string(containsString("<span>/dme/bulk</span>")))
                    .andExpect(content().string(containsString("<span>/mnt/archive</span>")))
                    .andExpect(content().string(containsString("title=\"unresolved-config\"")))
                    .andExpect(content().string(containsString(">unresolved-config<")));

            mvc.perform(get("/dme/migrationtask?taskId=bulk&scope=all&boardPage=2&pageSize=200")
                    .contextPath("/dme").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Total Size Migrated")))
                    .andExpect(content().string(containsString("1 items migrated successfully out of 201")))
                    .andExpect(content().string(containsString("1200 bytes")))
                    .andExpect(content().string(containsString(">2026-01-02 03:04<")))
                    .andExpect(content().string(matchesPattern("(?s).*<dt>Move/Rename</dt>\\s*<dd></dd>.*")))
                    .andExpect(content().string(containsString("<dd>-</dd>")))
                    .andExpect(content().string(containsString(">IN_PROGRESS<")))
                    .andExpect(content().string(containsString(">COMPLETED<")))
                    .andExpect(content().string(matchesPattern("(?s).*<dt>Path</dt>\\s*<dd>\\s*"
                            + "<a href=\"/dme/collection\\?path=/dme/project&amp;action=displayOnly\""
                            + " target=\"_blank\"\\s+rel=\"noopener\">/dme/project</a>\\s*</dd>.*")))
                    .andExpect(content().string(matchesPattern("(?s).*<td>\\s*"
                            + "<a href=\"/dme/datafile\\?path=/a%2B%3C%26\\.txt&amp;action=displayOnly\""
                            + " target=\"_blank\"\\s+rel=\"noopener\">/a\\+&lt;&amp;\\.txt</a>\\s*</td>.*")))
                    .andExpect(content().string(containsString("From Archive")))
                    .andExpect(content().string(containsString("<span>/dme/bulk</span>")))
                    .andExpect(content().string(containsString("title=\"to-config\"")))
                    .andExpect(content().string(containsString("<span>dme-target</span>")))
                    .andExpect(content().string(containsString("<span>/dme/a.txt</span>")))
                    .andExpect(content().string(containsString(
                            "/dme/migrationtask/export?taskId=bulk&amp;scope=mine&amp;boardPage=2&amp;pageSize=200")))
                    .andExpect(content().string(containsString(
                            "/dme/migrationtask?taskId=bulk&amp;scope=mine&amp;boardPage=2&amp;pageSize=200&amp;page=2")))
                    .andExpect(content().string(containsString("/dme/migrationtasks?scope=mine&amp;page=2&amp;pageSize=200")));

            mvc.perform(get("/migrationtask?taskId=move&boardPage=2").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("<dt>Type</dt><dd>DATA_OBJECT</dd>")))
                    .andExpect(content().string(matchesPattern("(?s).*<dt>Move/Rename</dt>\\s*<dd>Yes</dd>.*")))
                    .andExpect(content().string(containsString(">2026-01-03 05:06<")))
                    .andExpect(content().string(containsString(">2026-01-04 07:08<")))
                    .andExpect(content().string(containsString("Total files: <span>1</span>")))
                    .andExpect(content().string(matchesPattern("(?s).*<td>\\s*"
                            + "<a href=\"/datafile\\?path=/collection/renamed\\.txt&amp;action=displayOnly\""
                            + " target=\"_blank\"\\s+rel=\"noopener\">/collection/renamed\\.txt</a>\\s*</td>.*")))
                    .andExpect(content().string(containsString("<td>COMPLETED</td>")))
                    .andExpect(content().string(containsString(">42 B<")));

            mvc.perform(get("/migrationtask?taskId=other").session(session))
                    .andExpect(content().string(containsString("Migration task not found.")));

            mvc.perform(get("/migrationtasks").session(session))
                    .andExpect(content().string(containsString("Search Filters")))
                    .andExpect(content().string(containsString("id=\"migrationFilters\" class=\"panel-collapse collapse\"")))
                    .andExpect(content().string(not(containsString("name=\"configurationId\""))))
                    .andExpect(content().string(not(containsString("name=\"userId\""))));

            mvc.perform(get("/migrationtasks?type=COLLECTION&statusOrResult=FAILED&createdFrom=2026-01-01"
                    + "&createdTo=2026-01-31&configurationId=other-config&userId=other").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("4 applied")))
                    .andExpect(content().string(containsString("value=\"COLLECTION\" selected=\"selected\"")))
                    .andExpect(content().string(containsString("value=\"2026-01-31\"")))
                    .andExpect(content().string(containsString(
                            "/migrationtasks?page=1&amp;pageSize=200&amp;scope=mine&amp;type=COLLECTION"
                                    + "&amp;statusOrResult=FAILED&amp;createdFrom=2026-01-01&amp;createdTo=2026-01-31")));
            assertTrue(lastQuery.contains("type=COLLECTION&statusOrResult=FAILED&createdFrom=2026-01-01"
                    + "&createdTo=2026-02-01"), lastQuery);
            assertFalse(lastQuery.contains("configurationId") || lastQuery.contains("userId"), lastQuery);
            mvc.perform(get("/migrationtask?taskId=move&scope=mine&boardPage=2&summaryFilter=all").session(session))
                    .andExpect(content().string(containsString(
                            "href=\"/migrationtasks?scope=mine&amp;page=2&amp;pageSize=200&amp;type=COLLECTION"
                                    + "&amp;statusOrResult=FAILED&amp;createdFrom=2026-01-01&amp;createdTo=2026-01-31"
                                    + "&amp;summaryFilter=all\"")));

            mvc.perform(get("/migrationtasks?type=BOGUS&createdFrom=2026-02-01&createdTo=2026-01-01")
                    .session(session))
                    .andExpect(content().string(containsString("Created From must be on or before Created To.")));
        } finally {
            api.stop(0);
        }
    }

    @Test
    void summaryFilterIsPaginatedAndRestoredFromTaskDetails() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/tasks", this::serveSummaryTask);
        api.start();
        try {
            var controller = new HpcMigrationTaskBoardController();
            ReflectionTestUtils.setField(controller, "migrationTasksURL",
                    "http://127.0.0.1:" + api.getAddress().getPort() + "/tasks");
            var resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            var engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var views = new ThymeleafViewResolver();
            views.setTemplateEngine(engine);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setViewResolvers(views).build();
            var session = new MockHttpSession();
            var user = new HpcUserDTO();
            user.setUserId("owner");
            user.setUserRole("USER");
            session.setAttribute("hpcUser", user);
            session.setAttribute("hpcUserToken", "fixture");

            var boardResponse = mvc.perform(get("/dme/migrationtasks").contextPath("/dme").session(session)
                    .param("page", "2").param("pageSize", "200").param("summaryFilter", "long-running"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String boardQuery = lastQuery;
            assertTrue(boardQuery.contains("page=2&pageSize=200&scope=mine&summaryFilter=long-running"), boardQuery);
            assertTrue(boardResponse.contains("Current page <span>2</span> of <span>3</span>"));
            assertTrue(boardResponse.contains("aria-pressed=\"true\""));
            assertTrue(boardResponse.contains("RECEIVED</span>"));
            assertTrue(boardResponse.contains("IN_PROGRESS</span>"));
            assertTrue(boardResponse.contains("aria-label=\"Long-running task\">Long-running</span>"));
            assertTrue(boardResponse.contains(
                    "/dme/migrationtasks?page=1&amp;pageSize=200&amp;scope=mine&amp;summaryFilter=completed"));
            assertTrue(boardResponse.contains(
                    "/dme/migrationtasks?page=1&amp;pageSize=200&amp;scope=mine&amp;summaryFilter=failed"));
            assertTrue(boardResponse.contains(
                    "/dme/migrationtasks?page=1&amp;pageSize=200&amp;scope=mine&amp;summaryFilter=all"));
            assertTrue(boardResponse.contains(
                    "/dme/migrationtasks?page=3&amp;pageSize=200&amp;scope=mine&amp;summaryFilter=long-running"));
            assertTrue(boardResponse.contains(
                    "/dme/migrationtask?taskId=waiting&amp;scope=mine&amp;boardPage=2&amp;pageSize=200"
                            + "&amp;summaryFilter=long-running"));

            mvc.perform(get("/dme/migrationtask?taskId=waiting&scope=mine&boardPage=2&pageSize=200"
                    + "&summaryFilter=long-running").contextPath("/dme").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString(
                            "/dme/migrationtask/export?taskId=waiting&amp;scope=mine&amp;boardPage=2&amp;pageSize=200"
                                    + "&amp;summaryFilter=long-running")))
                    .andExpect(content().string(containsString(
                            "/dme/migrationtasks?scope=mine&amp;page=2&amp;pageSize=200&amp;summaryFilter=long-running")));
        } finally {
            api.stop(0);
        }
    }

    @Test
    void summaryTilesShowZeroCountsAndStayHiddenWhenSummaryIsUnavailable() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/tasks", this::serveSummaryState);
        api.start();
        try {
            var controller = new HpcMigrationTaskBoardController();
            ReflectionTestUtils.setField(controller, "migrationTasksURL",
                    "http://127.0.0.1:" + api.getAddress().getPort() + "/tasks");
            var resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            var engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var views = new ThymeleafViewResolver();
            views.setTemplateEngine(engine);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setViewResolvers(views).build();
            var session = new MockHttpSession();
            var user = new HpcUserDTO();
            user.setUserId("owner");
            user.setUserRole("USER");
            session.setAttribute("hpcUser", user);
            session.setAttribute("hpcUserToken", "fixture");

            mvc.perform(get("/migrationtasks?summaryFilter=all").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("migration-summary-tile")))
                    .andExpect(content().string(containsString(">0</span>")));
            mvc.perform(get("/migrationtasks?summaryFilter=completed").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString(
                            "role=\"group\" aria-label=\"Migration task summary\""))));
        } finally {
            api.stop(0);
        }
    }

    @Test
    void categoryEndpointFindsLaterFailuresAndReturnsMatchingLongRunningRows() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/tasks", this::serveCategoryTask);
        api.start();
        try {
            var controller = new HpcMigrationTaskBoardController();
            ReflectionTestUtils.setField(controller, "migrationTasksURL",
                    "http://127.0.0.1:" + api.getAddress().getPort() + "/tasks");
            var resolver = new ClassLoaderTemplateResolver();
            resolver.setPrefix("templates/");
            resolver.setSuffix(".html");
            resolver.setTemplateMode("HTML");
            var engine = new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var views = new ThymeleafViewResolver();
            views.setTemplateEngine(engine);
            var mvc = MockMvcBuilders.standaloneSetup(controller).setViewResolvers(views).build();
            var session = new MockHttpSession();
            var user = new HpcUserDTO();
            user.setUserId("owner");
            user.setUserRole("USER");
            session.setAttribute("hpcUser", user);
            session.setAttribute("hpcUserToken", "fixture");

            var allTasks = mvc.perform(get("/migrationtasks?page=1&pageSize=200&summaryFilter=all").session(session))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertTrue(lastQuery.contains("page=1&pageSize=200&scope=mine&summaryFilter=all"), lastQuery);
            assertTrue(allTasks.contains("Total Records: <span>401</span>"));
            assertTrue(allTasks.contains(">recent<"));
            assertFalse(allTasks.contains(">failed-later<"));
            assertTrue(allTasks.contains(
                    "/migrationtasks?page=2&amp;pageSize=200&amp;scope=mine&amp;summaryFilter=all"));

            var failures = mvc.perform(get("/migrationtasks?page=1&pageSize=200&summaryFilter=failed").session(session))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertTrue(lastQuery.contains("summaryFilter=failed"), lastQuery);
            assertTrue(failures.contains("Total Records: <span>3</span>"));
            assertTrue(failures.contains(">failed-later<"));
            assertTrue(failures.contains("Completed"));
            assertTrue(failures.contains(">5</span>"));
            assertTrue(failures.contains(">3</span>"));
            assertTrue(failures.contains(">2</span>"));

            var longRunning = mvc.perform(
                    get("/migrationtasks?page=1&pageSize=200&summaryFilter=long-running").session(session))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertTrue(lastQuery.contains("summaryFilter=long-running"), lastQuery);
            assertTrue(longRunning.contains("Total Records: <span>2</span>"));
            assertTrue(longRunning.contains("RECEIVED</span>"));
            assertTrue(longRunning.contains("IN_PROGRESS</span>"));
            assertEquals(2, longRunning.split("aria-label=\"Long-running task\">Long-running</span>", -1).length - 1);
        } finally {
            api.stop(0);
        }
    }

    private void serveSummaryTask(HttpExchange exchange) throws IOException {
        try (exchange) {
            lastQuery = exchange.getRequestURI().getRawQuery();
            if (!"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            String body = switch (exchange.getRequestURI().getPath()) {
                case "/tasks" -> """
                        {"tasks":[
                          {"taskId":"waiting","type":"COLLECTION","status":"RECEIVED","active":true,"longRunning":true},
                          {"taskId":"running","type":"COLLECTION","status":"IN_PROGRESS","active":true,"longRunning":true}
                        ],"summaryCounts":{"completedCount":5,"failedCount":3,"longRunningCount":401},
                        "page":2,"pageSize":200,"totalCount":401}
                        """;
                case "/tasks/waiting" -> """
                        {"task":{"taskId":"waiting","type":"COLLECTION","status":"RECEIVED","active":true},
                        "files":[],"page":1,"pageSize":200,"totalCount":0}
                        """;
                default -> null;
            };
            writeJsonResponse(exchange, body);
        }
    }

    private void serveSummaryState(HttpExchange exchange) throws IOException {
        try (exchange) {
            lastQuery = exchange.getRequestURI().getRawQuery();
            if (!"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            String body = lastQuery != null && lastQuery.contains("summaryFilter=completed")
                    ? """
                            {"tasks":[],"page":1,"pageSize":200,"totalCount":0}
                            """
                    : """
                            {"tasks":[],"summaryCounts":{"completedCount":0,"failedCount":0,"longRunningCount":0},
                            "page":1,"pageSize":200,"totalCount":0}
                            """;
            writeJsonResponse(exchange, body);
        }
    }

    private void serveCategoryTask(HttpExchange exchange) throws IOException {
        try (exchange) {
            lastQuery = exchange.getRequestURI().getRawQuery();
            if (!"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            String body = lastQuery != null && lastQuery.contains("summaryFilter=failed")
                    ? """
                            {"tasks":[
                              {"taskId":"failed-later","type":"COLLECTION","result":"FAILED","active":false},
                              {"taskId":"failed-later-2","type":"COLLECTION","result":"FAILED","active":false},
                              {"taskId":"failed-later-3","type":"COLLECTION","result":"FAILED","active":false}
                            ],"summaryCounts":{"completedCount":5,"failedCount":3,"longRunningCount":2},
                            "page":1,"pageSize":200,"totalCount":3}
                            """
                    : lastQuery != null && lastQuery.contains("summaryFilter=long-running")
                            ? """
                                    {"tasks":[
                                      {"taskId":"waiting","type":"COLLECTION","status":"RECEIVED","active":true,
                                       "longRunning":true},
                                      {"taskId":"running","type":"COLLECTION","status":"IN_PROGRESS","active":true,
                                       "longRunning":true}
                                    ],"summaryCounts":{"completedCount":5,"failedCount":3,"longRunningCount":2},
                                    "page":1,"pageSize":200,"totalCount":2}
                                    """
                            : """
                                    {"tasks":[{"taskId":"recent","type":"COLLECTION","status":"IN_PROGRESS",
                                      "active":true}],"summaryCounts":{"completedCount":5,"failedCount":3,
                                      "longRunningCount":2},"page":1,"pageSize":200,"totalCount":401}
                                    """;
            writeJsonResponse(exchange, body);
        }
    }

    private void writeJsonResponse(HttpExchange exchange, String body) throws IOException {
        if (body == null) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void serveTask(HttpExchange exchange) throws IOException {
        try (exchange) {
            String query = exchange.getRequestURI().getRawQuery();
            lastQuery = query;
            if (!"Bearer fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    || query == null || !query.contains("scope=mine")) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            String body = switch (exchange.getRequestURI().getPath()) {
                case "/tasks" -> """
                        {"tasks":[%s,%s],"page":2,"pageSize":200,"totalCount":202}
                        """.formatted(TASK, MOVE);
                case "/tasks/bulk" -> """
                        {"task":%s,"page":1,"pageSize":200,"totalCount":201,"totalMigratedBytes":1200,
                         "successfulItemCount":1,
                         "files":[{"taskId":"file","type":"DATA_OBJECT_METADATA_UPDATE","result":"COMPLETED",
                                   "active":false,"size":1200,"path":"/a+<&.txt",
                                   "targetConfigurationId":"to-config","targetBucket":"dme-target",
                                   "targetObjectId":"/dme/a.txt"}]}
                        """.formatted(TASK);
                case "/tasks/move" -> """
                        {"task":%s,"files":[%s],"page":1,"pageSize":200,"totalCount":1,"totalMigratedBytes":42,
                         "successfulItemCount":1}
                        """.formatted(MOVE, MOVE);
                case "/tasks/failed" -> """
                        {"task":%s,"files":[],"page":1,"pageSize":200,"totalCount":0}
                        """.formatted(FAILED);
                case "/tasks/failed-move" -> """
                        {"task":{"taskId":"failed-move","type":"COLLECTION","result":"FAILED","active":false,
                                 "alignArchivePath":true},"files":[],"page":1,"pageSize":200,"totalCount":0}
                        """;
                case "/tasks/single" -> """
                        {"task":%s,"files":[],"page":1,"pageSize":200,"totalCount":0}
                        """.formatted(SINGLE_FAILED);
                default -> null;
            };
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
