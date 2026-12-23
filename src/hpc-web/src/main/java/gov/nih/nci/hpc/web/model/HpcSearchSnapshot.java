package gov.nih.nci.hpc.web.model;

public class HpcSearchSnapshot {
	private String userId;
	private String searchId;
	private String criteriaName;
	private HpcSearch search;

	public String getUserId() {
		return userId;
	}

	public void setUserId(String userId) {
		this.userId = userId;
	}

	public String getSearchId() {
		return searchId;
	}

	public void setSearchId(String searchId) {
		this.searchId = searchId;
	}

	public String getCriteriaName() {
		return criteriaName;
	}

	public void setCriteriaName(String criteriaName) {
		this.criteriaName = criteriaName;
	}

	public HpcSearch getSearch() {
		return search;
	}

	public void setSearch(HpcSearch search) {
		this.search = search;
	}
}
