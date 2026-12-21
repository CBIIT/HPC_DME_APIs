/**
 * HpcSqlExceptionDiagnosticsTest.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;

/**
 * HpcSqlExceptionDiagnostics tests.
 */
public class HpcSqlExceptionDiagnosticsTest {
	/**
	 * A pool's wrapper (no SQL state or error code) is described with the driver exception's codes and
	 * the cause chain's class names, without any exception message.
	 */
	@Test
	public void testDescribeUsesDriverCodesWithoutMessages() {
		SQLException driver = new SQLException("user secret-user, password secret-password rejected", "28000", 1017);
		SQLException wrapper = new SQLException("Cannot create PoolableConnectionFactory (secret-password)", driver);

		String description = HpcSqlExceptionDiagnostics.describe(wrapper);

		assertEquals("SQL state: 28000, error code: 1017, causes: java.sql.SQLException < java.sql.SQLException",
				description);
		assertFalse(description.contains("secret"));
	}

	/**
	 * The deepest SQLException is found past a non-SQL cause, and the exception itself is returned
	 * when no cause is a SQLException.
	 */
	@Test
	public void testDeepestSqlException() {
		SQLException driver = new SQLException("driver", "08001", 17002);
		SQLException wrapper = new SQLException("wrapper", new RuntimeException("runtime", driver));
		assertSame(driver, HpcSqlExceptionDiagnostics.deepestSqlException(wrapper));

		SQLException single = new SQLException("single", new java.io.IOException("io"));
		assertSame(single, HpcSqlExceptionDiagnostics.deepestSqlException(single));
	}

	/**
	 * A cyclic cause chain ends at the depth limit (MAX_CAUSE_DEPTH causes, an even number, end on
	 * the exception itself) when looking for the deepest SQLException.
	 */
	@Test
	public void testDeepestSqlExceptionCyclicChain() {
		SQLException a = new SQLException("a");
		SQLException b = new SQLException("b", a);
		a.initCause(b);
		assertSame(a, HpcSqlExceptionDiagnostics.deepestSqlException(a));
	}

	/**
	 * The cause chain names the exception classes, without messages, and stops at the depth limit,
	 * which also bounds a cyclic chain.
	 */
	@Test
	public void testCauseChain() {
		SQLException e = new SQLException("secret-password rejected",
				new java.io.IOException("io", new javax.net.ssl.SSLHandshakeException("tls")));
		assertEquals("java.sql.SQLException < java.io.IOException < javax.net.ssl.SSLHandshakeException",
				HpcSqlExceptionDiagnostics.causeChain(e));
		assertFalse(HpcSqlExceptionDiagnostics.causeChain(e).contains("secret-password"));

		Throwable deep = new SQLException("bottom");
		for (int i = 0; i < 20; i++) {
			deep = new SQLException("level", deep);
		}
		assertEquals(HpcSqlExceptionDiagnostics.MAX_CAUSE_DEPTH + 1,
				HpcSqlExceptionDiagnostics.causeChain(deep).split(" < ").length);

		SQLException a = new SQLException("a");
		SQLException b = new SQLException("b", a);
		a.initCause(b);
		assertEquals(HpcSqlExceptionDiagnostics.MAX_CAUSE_DEPTH + 1,
				HpcSqlExceptionDiagnostics.causeChain(a).split(" < ").length);
	}
}
