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
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HpcMigrationTaskBoardControllerTest {
    private static final String TASK = """
            {"taskId":"bulk","type":"COLLECTION","status":"IN_PROGRESS","active":true,"percentComplete":25,
             "sourceConfigurationId":"from-config","sourceBucket":"dme-cloudian","sourceStorageClass":"GLACIER_IR",
             "sourceObjectId":"/dme/bulk","sourcePosixPath":"/mnt/archive",
             "targetConfigurationId":"unresolved-config"}
            """;
    private static final String MOVE = """
            {"taskId":"move","type":"DATA_OBJECT","typeLabel":"Move / Rename","result":"COMPLETED",
             "active":false,"path":"/collection/renamed.txt","size":42}
            """;

    private static final String FAILED = """
            {"taskId":"failed","type":"COLLECTION","result":"FAILED","active":false}
            """;

    private static final String SINGLE_FAILED = """
            {"taskId":"single","type":"DATA_OBJECT","result":"FAILED","active":false}
            """;

    private volatile String lastQuery;
    private volatile String lastRetry;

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

            mvc.perform(get("/migrationtask?taskId=failed&scope=mine").session(session))
                    .andExpect(content().string(containsString("fa fa-repeat")))
                    .andExpect(content().string(containsString("fa fa-refresh")));
            mvc.perform(get("/migrationtask?taskId=single&scope=mine").session(session))
                    .andExpect(content().string(containsString("fa fa-repeat")))
                    .andExpect(content().string(containsString("fa fa-refresh")));
            mvc.perform(get("/migrationtask?taskId=move&scope=mine").session(session))
                    .andExpect(content().string(not(containsString("fa fa-refresh"))));

            var result = mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION").param("failedItemsOnly", "true").param("scope", "mine")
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
                    .param("type", "COLLECTION").param("failedItemsOnly", "false").param("scope", "mine"))
                    .andExpect(flash().attribute("retryFailedItemsOnly", false));
            assertEquals("POST /collection/migrate/failed/retry?failedItemsOnly=false", lastRetry);

            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "single")
                    .param("type", "DATA_OBJECT").param("failedItemsOnly", "true").param("scope", "mine"))
                    .andExpect(flash().attribute("retryTaskId", "new-task"))
                    .andExpect(flash().attribute("retryFailedItemsOnly", true));
            assertEquals("POST /dataObject/migrate/single/retry?null", lastRetry);

            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "done")
                    .param("type", "COLLECTION").param("scope", "mine"))
                    .andExpect(flash().attribute("retryError",
                            "Retry migration request is not successful: Collection migration task already completed"));

            admin.setUserRole("USER");
            lastRetry = null;
            mvc.perform(post("/migrationtask/retry").session(session).param("taskId", "failed")
                    .param("type", "COLLECTION").param("scope", "mine"))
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
                    .andExpect(content().string(containsString("1200 bytes")))
                    .andExpect(content().string(containsString(">IN_PROGRESS<")))
                    .andExpect(content().string(containsString(">COMPLETED<")))
                    .andExpect(content().string(containsString("/a&lt;&amp;.txt")))
                    .andExpect(content().string(containsString("From Archive")))
                    .andExpect(content().string(containsString("<span>/dme/bulk</span>")))
                    .andExpect(content().string(containsString("title=\"to-config\"")))
                    .andExpect(content().string(containsString("<span>dme-target</span>")))
                    .andExpect(content().string(containsString("<span>/dme/a.txt</span>")))
                    .andExpect(content().string(containsString(
                            "/dme/migrationtask?taskId=bulk&amp;scope=mine&amp;boardPage=2&amp;pageSize=200&amp;page=2")))
                    .andExpect(content().string(containsString("/dme/migrationtasks?scope=mine&amp;page=2&amp;pageSize=200")));

            mvc.perform(get("/migrationtask?taskId=move&boardPage=2").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString(">Move / Rename<")))
                    .andExpect(content().string(containsString("Total files: <span>1</span>")))
                    .andExpect(content().string(containsString("<td>/collection/renamed.txt</td>")))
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
            mvc.perform(get("/migrationtask?taskId=move&scope=mine&boardPage=2").session(session))
                    .andExpect(content().string(containsString(
                            "href=\"/migrationtasks?scope=mine&amp;page=2&amp;pageSize=200&amp;type=COLLECTION"
                                    + "&amp;statusOrResult=FAILED&amp;createdFrom=2026-01-01&amp;createdTo=2026-01-31\"")));

            mvc.perform(get("/migrationtasks?type=BOGUS&createdFrom=2026-02-01&createdTo=2026-01-01")
                    .session(session))
                    .andExpect(content().string(containsString("Created From must be on or before Created To.")));
        } finally {
            api.stop(0);
        }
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
                         "files":[{"taskId":"file","type":"DATA_OBJECT","result":"COMPLETED",
                                   "active":false,"size":1200,"path":"/a<&.txt",
                                   "targetConfigurationId":"to-config","targetBucket":"dme-target",
                                   "targetObjectId":"/dme/a.txt"}]}
                        """.formatted(TASK);
                case "/tasks/move" -> """
                        {"task":%s,"files":[%s],"page":1,"pageSize":200,"totalCount":1,"totalMigratedBytes":42}
                        """.formatted(MOVE, MOVE);
                case "/tasks/failed" -> """
                        {"task":%s,"files":[],"page":1,"pageSize":200,"totalCount":0}
                        """.formatted(FAILED);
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
