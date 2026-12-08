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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
        } finally {
            api.stop(0);
        }
    }

    private void serveTask(HttpExchange exchange) throws IOException {
        try (exchange) {
            String query = exchange.getRequestURI().getRawQuery();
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
