package gov.nih.nci.hpc.integration.irods.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;

import org.irods.jargon.core.protovalues.FilePermissionEnum;
import org.irods.jargon.core.protovalues.UserTypeEnum;
import org.irods.jargon.core.pub.CollectionAndDataObjectListAndSearchAO;
import org.irods.jargon.core.pub.domain.UserFilePermission;
import org.irods.jargon.core.query.CollectionAndDataObjectListingEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import gov.nih.nci.hpc.domain.datamanagement.HpcPermission;
import gov.nih.nci.hpc.domain.datamanagement.HpcPermissionForCollection;

/**
 * Tests for the child collection permission listing in HpcDataManagementProxyImpl.
 */
class HpcDataManagementProxyImplTest {

	private static final String BASE_PATH = "/zone/home";
	private static final Object TOKEN = new Object();

	private HpcDataManagementProxyImpl proxy;
	private CollectionAndDataObjectListAndSearchAO listAO;

	/**
	 * Create the proxy (its constructor is private for Spring) with a mocked iRODS
	 * connection and listing access object.
	 *
	 * @throws Exception if the proxy cannot be created or wired.
	 */
	@BeforeEach
	void setUp() throws Exception {
		HpcIRODSConnection irodsConnection = mock(HpcIRODSConnection.class);
		listAO = mock(CollectionAndDataObjectListAndSearchAO.class);
		when(irodsConnection.getBasePath()).thenReturn(BASE_PATH);
		when(irodsConnection.getCollectionAndDataObjectListAndSearchAO(TOKEN)).thenReturn(listAO);

		Constructor<HpcDataManagementProxyImpl> constructor = HpcDataManagementProxyImpl.class
				.getDeclaredConstructor();
		constructor.setAccessible(true);
		proxy = constructor.newInstance();
		Field field = HpcDataManagementProxyImpl.class.getDeclaredField("irodsConnection");
		field.setAccessible(true);
		field.set(proxy, irodsConnection);
	}

	/*
	 * Test Case: the ACL listing spans two pages.
	 * Expected: the second page is requested at the last entry's count, and the
	 * user's permissions from both pages are returned.
	 */
	@Test
	void testAcquireChildrenCollectionsPermissionForUserReadsAllPages() throws Exception {
		when(listAO.listCollectionsUnderPathWithPermissions(BASE_PATH, 0, true)).thenReturn(List.of(
				buildEntry("A", 2, false, buildPermission("user1", FilePermissionEnum.OWN),
						buildPermission("other", FilePermissionEnum.READ)),
				buildEntry("B", 3, false, buildPermission("other", FilePermissionEnum.READ))));
		when(listAO.listCollectionsUnderPathWithPermissions(BASE_PATH, 3, true)).thenReturn(List.of(
				buildEntry("C", 0, true, buildPermission("user1", FilePermissionEnum.WRITE))));

		List<HpcPermissionForCollection> permissions = proxy.acquireChildrenCollectionsPermissionForUser(TOKEN,
				null, "user1");

		assertEquals(2, permissions.size());
		assertEquals("/A", permissions.get(0).getCollectionPath());
		assertEquals(HpcPermission.OWN, permissions.get(0).getPermission());
		assertEquals("/C", permissions.get(1).getCollectionPath());
		assertEquals(HpcPermission.WRITE, permissions.get(1).getPermission());
		verify(listAO, times(2)).listCollectionsUnderPathWithPermissions(eq(BASE_PATH), anyInt(), eq(true));
	}

	/*
	 * Test Case: the listing fits in one page.
	 * Expected: only one page is requested.
	 */
	@Test
	void testAcquireChildrenCollectionsPermissionForUserSinglePage() throws Exception {
		when(listAO.listCollectionsUnderPathWithPermissions(BASE_PATH, 0, true)).thenReturn(
				List.of(buildEntry("A", 0, true, buildPermission("user1", FilePermissionEnum.READ))));

		List<HpcPermissionForCollection> permissions = proxy.acquireChildrenCollectionsPermissionForUser(TOKEN,
				null, "user1");

		assertEquals(1, permissions.size());
		verify(listAO, times(1)).listCollectionsUnderPathWithPermissions(anyString(), anyInt(), eq(true));
	}

	/*
	 * Test Case: a non-final page whose last entry does not advance the offset.
	 * Expected: the listing stops and returns what was collected instead of
	 * looping forever or failing.
	 */
	@Test
	void testAcquireChildrenCollectionsPermissionForUserStopsWhenOffsetDoesNotAdvance() throws Exception {
		when(listAO.listCollectionsUnderPathWithPermissions(BASE_PATH, 0, true)).thenReturn(
				List.of(buildEntry("A", 0, false, buildPermission("user1", FilePermissionEnum.READ))));

		List<HpcPermissionForCollection> permissions = proxy.acquireChildrenCollectionsPermissionForUser(TOKEN,
				null, "user1");

		assertEquals(1, permissions.size());
		assertEquals("/A", permissions.get(0).getCollectionPath());
		verify(listAO, times(1)).listCollectionsUnderPathWithPermissions(anyString(), anyInt(), eq(true));
	}

	/*
	 * Test Case: collection B's ACL rows fill a whole page, so Jargon returns an
	 * empty page after the first (non-final) page.
	 * Expected: the permissions collected before the empty page are returned.
	 */
	@Test
	void testAcquireChildrenCollectionsPermissionForUserReturnsPartialListOnEmptyPage() throws Exception {
		when(listAO.listCollectionsUnderPathWithPermissions(BASE_PATH, 0, true)).thenReturn(
				List.of(buildEntry("A", 1, false, buildPermission("user1", FilePermissionEnum.OWN))));
		when(listAO.listCollectionsUnderPathWithPermissions(BASE_PATH, 1, true)).thenReturn(List.of());

		List<HpcPermissionForCollection> permissions = proxy.acquireChildrenCollectionsPermissionForUser(TOKEN,
				null, "user1");

		assertEquals(1, permissions.size());
		assertEquals("/A", permissions.get(0).getCollectionPath());
		assertEquals(HpcPermission.OWN, permissions.get(0).getPermission());
		verify(listAO, times(2)).listCollectionsUnderPathWithPermissions(eq(BASE_PATH), anyInt(), eq(true));
	}

	/**
	 * Build a listing entry as Jargon returns it.
	 *
	 * @param name        The collection name under the base path.
	 * @param count       The row count where this entry ends.
	 * @param lastResult  Whether this is the last entry of the listing.
	 * @param permissions The ACL entries of the collection.
	 * @return The listing entry.
	 */
	private CollectionAndDataObjectListingEntry buildEntry(String name, int count, boolean lastResult,
			UserFilePermission... permissions) {
		CollectionAndDataObjectListingEntry entry = new CollectionAndDataObjectListingEntry();
		entry.setPathOrName(BASE_PATH + "/" + name);
		entry.setCount(count);
		entry.setLastResult(lastResult);
		entry.setUserFilePermission(List.of(permissions));
		return entry;
	}

	/**
	 * Build an ACL entry for a user.
	 *
	 * @param userName   The user name.
	 * @param permission The iRODS permission.
	 * @return The ACL entry.
	 */
	private UserFilePermission buildPermission(String userName, FilePermissionEnum permission) {
		return new UserFilePermission(userName, "1", permission, UserTypeEnum.RODS_USER, "zone");
	}
}
