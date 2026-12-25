package gov.nih.nci.hpc.web.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermission;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataManagementModelDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDataManagementRulesDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcDocDataManagementRulesDTO;
import gov.nih.nci.hpc.dto.datamanagement.HpcUserPermsForCollectionsDTO;
import gov.nih.nci.hpc.web.HpcWebException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

class HpcBasePathPermissionsTest {

    @Test
    void refreshesPermissionsForDistinctConfiguredPathsIncludingNestedPaths() throws Exception {
        var requestedQuery = new AtomicReference<String>();
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/collection/acl/user/example", exchange -> {
            requestedQuery.set(exchange.getRequestURI().getQuery());
            byte[] body = """
                    {"userId":"example","permissionsForCollections":[
                      {"collectionPath":"/direct","permission":"WRITE"},
                      {"collectionPath":"/doc/group-only","permission":"READ"},
                      {"collectionPath":"/restricted","permission":"NONE"}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        api.start();
        try {
            var session = new MockHttpSession();
            session.setAttribute("userDOCPermissions", new HpcUserPermsForCollectionsDTO());
            session.setAttribute("userBasePaths", List.of("/old"));
            session.setAttribute("basePaths", List.of("/old"));
            session.setAttribute("userExternalArchives", List.of("/old-archive"));
            HpcClientUtil.refreshBasePathPermissions(session,
                    buildModelWithPaths("/direct", "/doc/group-only", "/restricted", "/direct"),
                    "test-token", "example", buildPermissionsEndpoint(api), null, null);

            assertEquals("collectionPath=/direct&collectionPath=/doc/group-only&collectionPath=/restricted",
                    requestedQuery.get());
            var permissions = (HpcUserPermsForCollectionsDTO) session.getAttribute("userDOCPermissions");
            assertEquals(List.of(HpcPermission.WRITE, HpcPermission.READ, HpcPermission.NONE),
                    permissions.getPermissionsForCollections().stream().map(p -> p.getPermission()).toList());
            assertNull(session.getAttribute("userBasePaths"));
            assertNull(session.getAttribute("basePaths"));
            assertNull(session.getAttribute("userExternalArchives"));
        } finally {
            api.stop(0);
        }
    }

    @Test
    void batchesOneHundredPathsByEncodedUrlLengthAndMergesTheirPermissions() throws Exception {
        String[] paths = IntStream.range(0, 100)
                .mapToObj(i -> "/doc/" + "caf\u00e9 archive ".repeat(7) + i)
                .toArray(String[]::new);
        var requests = new AtomicInteger();
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/collection/acl/user/example", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                // Simulate a gateway rejecting an oversized URL before the permission lookup runs.
                if ((buildPermissionsEndpoint(api) + "/example?" + exchange.getRequestURI().getRawQuery()).length() > 4096) {
                    exchange.sendResponseHeaders(414, -1);
                    return;
                }
                String entries = Arrays.stream(exchange.getRequestURI().getQuery().split("&"))
                        .map(param -> "{\"collectionPath\":\"" + param.substring("collectionPath=".length())
                                + "\",\"permission\":\"READ\"}")
                        .collect(Collectors.joining(","));
                byte[] body = ("{\"userId\":\"example\",\"permissionsForCollections\":[" + entries + "]}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        api.start();
        try {
            var permissions = HpcClientUtil.getPermissionsForBasePaths(
                    buildModelWithPaths(paths), "test-token", "example", buildPermissionsEndpoint(api), null, null);
            assertTrue(requests.get() > 1);
            assertEquals(Arrays.asList(paths),
                    permissions.getPermissionsForCollections().stream().map(p -> p.getCollectionPath()).toList());
        } finally {
            api.stop(0);
        }
    }

    @Test
    void skipsLookupWhenNoBasePathsAreConfigured() {
        var permissions = HpcClientUtil.getPermissionsForBasePaths(
                new HpcDataManagementModelDTO(), "test-token", "example", "not a URL", null, null);

        assertEquals("example", permissions.getUserId());
        assertTrue(permissions.getPermissionsForCollections().isEmpty());
    }

    @Test
    void reportsApiFailureRatherThanReturningAnEmptyDropdown() throws Exception {
        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/collection/acl/user/example", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(500, -1);
            }
        });
        api.start();
        try {
            assertThrows(HpcWebException.class, () -> HpcClientUtil.getPermissionsForBasePaths(
                    buildModelWithPaths("/direct"), "test-token", "example", buildPermissionsEndpoint(api), null, null));
        } finally {
            api.stop(0);
        }
    }

    /**
     * Constructs a DOC model with one rule per path.
     * @param paths the configured paths
     * @return the DOC model
     */
    private static HpcDataManagementModelDTO buildModelWithPaths(String... paths) {
        var model = new HpcDataManagementModelDTO();
        var doc = new HpcDocDataManagementRulesDTO();
        for (String path : paths) {
            var rule = new HpcDataManagementRulesDTO();
            rule.setBasePath(path);
            doc.getRules().add(rule);
        }
        model.getDocRules().add(doc);
        return model;
    }

    /**
     * Builds the collection permission URL for a local test server.
     * @param api the local server
     * @return the collection permission endpoint
     */
    private static String buildPermissionsEndpoint(HttpServer api) {
        return "http://127.0.0.1:" + api.getAddress().getPort() + "/collection/acl/user";
    }
}
