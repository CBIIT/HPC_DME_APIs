package gov.nih.nci.hpc.dao.oracle.impl;

import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskResult;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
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

        HpcDataMigrationTaskResult mapped = mapper.mapRow(resultSet(created, completed), 0);

        assertEquals(created.getTime(), mapped.getCreated().getTimeInMillis());
        assertEquals(completed.getTime(), mapped.getCompleted().getTimeInMillis());

        HpcDataMigrationTaskResult inProgress = mapper.mapRow(resultSet(created, null), 0);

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

    private ResultSet resultSet(Timestamp created, Timestamp completed) {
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
