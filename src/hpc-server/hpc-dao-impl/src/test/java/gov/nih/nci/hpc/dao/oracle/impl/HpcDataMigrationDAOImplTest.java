package gov.nih.nci.hpc.dao.oracle.impl;

import gov.nih.nci.hpc.domain.model.HpcDataMigrationTaskResult;
import org.junit.Test;
import org.springframework.jdbc.core.RowMapper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.Timestamp;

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
