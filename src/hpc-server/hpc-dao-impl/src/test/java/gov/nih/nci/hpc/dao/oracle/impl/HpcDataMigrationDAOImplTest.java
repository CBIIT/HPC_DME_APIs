package gov.nih.nci.hpc.dao.oracle.impl;

import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskResult;
import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskStatus;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class HpcDataMigrationDAOImplTest {

    @Test
    public void mapsCreatedAndCompletedIndependentlyAndAllowsNullCompletion() throws Exception {
        Constructor<HpcDataMigrationDAOImpl> constructor = HpcDataMigrationDAOImpl.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        HpcDataMigrationDAOImpl dao = constructor.newInstance();
        Field mapperField = HpcDataMigrationDAOImpl.class.getDeclaredField("dataMigrationTaskResultRowMapper");
        mapperField.setAccessible(true);
        @SuppressWarnings("unchecked")
        RowMapper<HpcDataMigrationTaskResult> mapper =
                (RowMapper<HpcDataMigrationTaskResult>) mapperField.get(dao);

        Timestamp created = Timestamp.valueOf("2026-01-02 03:04:05");
        Timestamp completed = Timestamp.valueOf("2026-01-02 04:05:06");

        HpcDataMigrationTaskResult mapped = mapper.mapRow(getResultSet(created, completed), 0);

        assertEquals(created.getTime(), mapped.getCreated().getTimeInMillis());
        assertEquals(completed.getTime(), mapped.getCompleted().getTimeInMillis());

        HpcDataMigrationTaskResult inProgress = mapper.mapRow(getResultSet(created, null), 0);

        assertEquals(created.getTime(), inProgress.getCreated().getTimeInMillis());
        assertNull(inProgress.getCompleted());
    }

    @Test
    public void summaryCountsUseTopLevelCategoriesAndBindOneCutoffPerLongRunningCount() throws Exception {
        CapturingJdbcTemplate jdbcTemplate = new CapturingJdbcTemplate();
        HpcDataMigrationDAOImpl dao = dao(jdbcTemplate);
        Timestamp createdFrom = Timestamp.valueOf("2026-01-01 00:00:00");
        Timestamp createdTo = Timestamp.valueOf("2026-02-01 00:00:00");
        Timestamp cutoff = Timestamp.valueOf("2026-01-31 00:00:00");

        Map<String, Integer> counts = dao.getDashboardMigrationTaskSummaryCounts("owner", "DATA_OBJECT", null,
                "from-config", createdFrom, createdTo, cutoff);

        Assert.assertTrue(jdbcTemplate.sql.contains("TASK.RESULT in ('COMPLETED', 'COMPLETED_IGNORED_ITEMS')"));
        Assert.assertTrue(jdbcTemplate.sql.contains("TASK.RESULT = 'FAILED'"));
        Assert.assertTrue(jdbcTemplate.sql.contains(
                "TASK.STATUS in ('RECEIVED', 'AUTO_TIERING_RECEIVED', 'IN_PROGRESS') and TASK.CREATED <= ?"));
        Assert.assertTrue(jdbcTemplate.sql.contains("TASK.PARENT_ID is null"));
        Assert.assertTrue(jdbcTemplate.sql.contains("not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT"));
        assertArrayEquals(new Object[] {
                "owner", "DATA_OBJECT", "from-config", createdFrom, createdTo,
                "owner", "DATA_OBJECT", "from-config", createdFrom, createdTo,
                cutoff, "owner", "DATA_OBJECT", "from-config", createdFrom, createdTo
        }, jdbcTemplate.parameters);
        assertEquals(3, counts.get("completed").intValue());
        assertEquals(2, counts.get("failed").intValue());
        assertEquals(1, counts.get("long-running").intValue());
    }

    @Test
    public void longRunningCountFiltersOpenStatusesAndBindsCutoffAfterOrdinaryFilters() throws Exception {
        CapturingJdbcTemplate jdbcTemplate = new CapturingJdbcTemplate();
        HpcDataMigrationDAOImpl dao = dao(jdbcTemplate);
        Timestamp cutoff = Timestamp.valueOf("2026-01-01 00:00:00");
        int count = dao.countDashboardMigrationTasks(true, "owner", "COLLECTION", null, null, null, null,
                "long-running", cutoff);
        Assert.assertTrue(jdbcTemplate.sql.contains("TASK.PARENT_ID is null"));
        Assert.assertTrue(jdbcTemplate.sql.contains("not exists (select 1 from HPC_DATA_MIGRATION_TASK_RESULT"));
        Assert.assertTrue(jdbcTemplate.sql.contains(
                "TASK.STATUS in ('RECEIVED', 'AUTO_TIERING_RECEIVED', 'IN_PROGRESS')"));
        Assert.assertTrue(jdbcTemplate.sql.contains("TASK.CREATED <= ?"));
        assertArrayEquals(new Object[] {"owner", "COLLECTION", cutoff}, jdbcTemplate.parameters);
        assertEquals(4, count);
    }

    @Test
    public void dashboardQueriesAndMappersPreserveArchiveFields() throws Exception {
        CapturingJdbcTemplate jdbcTemplate = new CapturingJdbcTemplate();
        HpcDataMigrationDAOImpl dao = dao(jdbcTemplate);
        for (boolean active : new boolean[] {true, false}) {
            dao.getDashboardMigrationTasks(active, null, null, null, null, null, null, 0, 10);
            Assert.assertTrue(jdbcTemplate.sql.contains("TASK.METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID"));
            Assert.assertTrue(jdbcTemplate.sql.contains("TASK.METADATA_TO_ARCHIVE_FILE_CONTAINER_ID"));
            Assert.assertTrue(jdbcTemplate.sql.contains("TASK.FROM_S3_ARCHIVE_LOCATION_FILE_ID"));
            assertEquals(!active, jdbcTemplate.sql.contains("TASK.TO_S3_ARCHIVE_LOCATION_FILE_ID"));
        }

        Method detailRows = HpcDataMigrationDAOImpl.class.getDeclaredMethod("getDashboardDetailRows", String.class,
                String.class);
        detailRows.setAccessible(true);
        String sql = (String) detailRows.invoke(dao, "TASK.ID = ?", null);
        Assert.assertTrue(sql.contains("TASK.TO_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID"));
        Assert.assertTrue(sql.contains("TASK.TO_S3_ARCHIVE_LOCATION_FILE_ID"));
        Assert.assertTrue(sql.contains("null, null, TASK.DATA_SIZE, 1, TASK.STATUS"));

        Method mapperMethod = HpcDataMigrationDAOImpl.class.getDeclaredMethod("dashboardMigrationTaskRowMapper",
                boolean.class);
        mapperMethod.setAccessible(true);
        for (boolean active : new boolean[] {true, false}) {
            @SuppressWarnings("unchecked")
            RowMapper<HpcDataMigrationTaskStatus> mapper =
                    (RowMapper<HpcDataMigrationTaskStatus>) mapperMethod.invoke(dao, active);
            HpcDataMigrationTaskStatus status = mapper.mapRow(getDashboardResultSet(), 0);
            if (active) {
                assertEquals("metadata-from", status.getTask().getMetadataFromArchiveFileContainerId());
                assertEquals("metadata-to", status.getTask().getMetadataToArchiveFileContainerId());
                assertEquals("recorded-from", status.getTask().getFromS3ArchiveLocation().getFileContainerId());
                assertEquals("from-key", status.getTask().getFromS3ArchiveLocation().getFileId());
            } else {
                assertEquals("metadata-from", status.getResult().getMetadataFromArchiveFileContainerId());
                assertEquals("metadata-to", status.getResult().getMetadataToArchiveFileContainerId());
                assertEquals("recorded-from", status.getResult().getFromS3ArchiveLocation().getFileContainerId());
                assertEquals("from-key", status.getResult().getFromS3ArchiveLocation().getFileId());
                assertEquals("recorded-to", status.getResult().getToS3ArchiveLocation().getFileContainerId());
                assertEquals("to-key", status.getResult().getToS3ArchiveLocation().getFileId());
            }
        }
    }

    private ResultSet getDashboardResultSet() {
        Map<String, String> values = Map.of(
                "TYPE", "DATA_OBJECT", "STATUS", "IN_PROGRESS", "RESULT", "COMPLETED",
                "METADATA_FROM_ARCHIVE_FILE_CONTAINER_ID", "metadata-from",
                "METADATA_TO_ARCHIVE_FILE_CONTAINER_ID", "metadata-to",
                "FROM_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID", "recorded-from",
                "FROM_S3_ARCHIVE_LOCATION_FILE_ID", "from-key",
                "TO_S3_ARCHIVE_LOCATION_FILE_CONTAINER_ID", "recorded-to",
                "TO_S3_ARCHIVE_LOCATION_FILE_ID", "to-key");
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] {ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getString" -> values.get((String) args[0]);
                    case "getTimestamp" -> null;
                    case "getBoolean", "wasNull" -> false;
                    case "getInt" -> 0;
                    case "getLong" -> 0L;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private HpcDataMigrationDAOImpl dao(JdbcTemplate jdbcTemplate) throws Exception {
        Constructor<HpcDataMigrationDAOImpl> constructor = HpcDataMigrationDAOImpl.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        HpcDataMigrationDAOImpl dao = constructor.newInstance();
        Field jdbcTemplateField = HpcDataMigrationDAOImpl.class.getDeclaredField("jdbcTemplate");
        jdbcTemplateField.setAccessible(true);
        jdbcTemplateField.set(dao, jdbcTemplate);
        return dao;
    }

    private static ResultSet countResultSet() {
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] {ResultSet.class},
                (proxy, method, args) -> {
                    if ("getInt".equals(method.getName())) {
                        return switch ((String) args[0]) {
                            case "COMPLETED_COUNT" -> 3;
                            case "FAILED_COUNT" -> 2;
                            case "LONG_RUNNING_COUNT" -> 1;
                            default -> throw new UnsupportedOperationException((String) args[0]);
                        };
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static class CapturingJdbcTemplate extends JdbcTemplate {
        private String sql;
        private Object[] parameters;

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            this.sql = sql;
            parameters = args;
            return List.of();
        }

        @Override
        public <T> T queryForObject(String sql, RowMapper<T> rowMapper, Object... args) {
            this.sql = sql;
            parameters = args;
            try {
                return rowMapper.mapRow(countResultSet(), 0);
            } catch (SQLException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            this.sql = sql;
            parameters = args;
            return requiredType.cast(4);
        }
    }

    private ResultSet getResultSet(Timestamp created, Timestamp completed) {
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, args) -> {
                    if ("getString".equals(method.getName())) {
                        String column = (String) args[0];
                        if ("TYPE".equals(column)) {
                            return "DATA_OBJECT";
                        }
                        if ("RESULT".equals(column)) {
                            return "COMPLETED";
                        }
                        return null;
                    }
                    if ("getTimestamp".equals(method.getName())) {
                        return "CREATED".equals(args[0]) ? created : completed;
                    }
                    if ("getBoolean".equals(method.getName())) {
                        return false;
                    }
                    if ("getLong".equals(method.getName())) {
                        return 0L;
                    }
                    if ("getObject".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
