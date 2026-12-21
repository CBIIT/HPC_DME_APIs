/**
 * HpcSqlExceptionDiagnostics.java
 *
 * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
 *
 * <p>Distributed under the OSI-approved BSD 3-Clause License. See
 * http://ncip.github.com/HPC/LICENSE.txt for details.
 */
package gov.nih.nci.hpc.util;

import java.sql.SQLException;

/**
 * HPC SQL Exception Diagnostics.
 *
 * <p>Describes a JDBC failure without exception messages, since a driver message may contain a
 * credential value: the SQL state and error code of the driver's exception (a connection pool such
 * as dbcp2 wraps it in one without them) and the class names of the cause chain.
 *
 * @author <a href="mailto:eran.rosenberg@nih.gov">Eran Rosenberg</a>
 */
public final class HpcSqlExceptionDiagnostics {
	// ---------------------------------------------------------------------//
	// Constants
	// ---------------------------------------------------------------------//

	// The maximum number of causes followed (also bounds a cyclic cause chain).
	static final int MAX_CAUSE_DEPTH = 10;

	// ---------------------------------------------------------------------//
	// Constructors
	// ---------------------------------------------------------------------//

	/** Not instantiated: static methods only. */
	private HpcSqlExceptionDiagnostics() {}

	// ---------------------------------------------------------------------//
	// Methods
	// ---------------------------------------------------------------------//

	/**
	 * Describe a JDBC failure for a log line, without any exception message.
	 *
	 * @param e The SQLException that was caught.
	 * @return The description, e.g. "SQL state: 28000, error code: 1017, causes: java.sql.SQLException
	 *         &lt; java.sql.SQLInvalidAuthorizationSpecException".
	 */
	public static String describe(SQLException e) {
		SQLException driverException = deepestSqlException(e);
		return "SQL state: " + driverException.getSQLState() + ", error code: " + driverException.getErrorCode()
				+ ", causes: " + causeChain(e);
	}

	/**
	 * Get the deepest SQLException in an exception's cause chain, i.e. the driver's exception when a
	 * connection pool wrapped it. At most MAX_CAUSE_DEPTH causes are followed.
	 *
	 * @param e The SQLException that was caught.
	 * @return The deepest SQLException in the cause chain (e itself if no cause is a SQLException).
	 */
	public static SQLException deepestSqlException(SQLException e) {
		SQLException deepest = e;
		Throwable cause = e.getCause();
		for (int depth = 0; cause != null && depth < MAX_CAUSE_DEPTH; depth++) {
			if (cause instanceof SQLException) {
				deepest = (SQLException) cause;
			}
			cause = cause.getCause();
		}
		return deepest;
	}

	/**
	 * Name the exception classes in a cause chain, e.g. to tell a network or TLS failure from a
	 * rejected credential. Exception messages are left out. At most MAX_CAUSE_DEPTH causes are named,
	 * which also bounds a cyclic chain (a cause that is its own cause ends the chain at once).
	 *
	 * @param e The exception.
	 * @return The class names, e.g. "java.sql.SQLException &lt; java.io.IOException".
	 */
	public static String causeChain(Throwable e) {
		StringBuilder chain = new StringBuilder(e.getClass().getName());
		Throwable cause = e.getCause();
		for (int depth = 0; cause != null && cause != e && depth < MAX_CAUSE_DEPTH; depth++) {
			chain.append(" < ").append(cause.getClass().getName());
			e = cause;
			cause = cause.getCause();
		}
		return chain.toString();
	}
}
