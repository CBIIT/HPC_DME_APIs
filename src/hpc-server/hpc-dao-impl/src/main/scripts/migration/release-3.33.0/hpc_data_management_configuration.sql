--
-- hpc_data_management_configuration.sql
--
-- Copyright SVG, Inc.
-- Copyright Leidos Biomedical Research, Inc
--
-- Distributed under the OSI-approved BSD 3-Clause License.
-- See http://ncip.github.com/HPC/LICENSE.txt for details.
--
--
-- @author <a href="mailto:dinhys@nih.gov">Yuri Dinh</a>
--

-- HPC_DATA_MANAGEMENT_CONFIGURATION
ALTER TABLE HPC_DATA_MANAGEMENT_CONFIGURATION add (
	RESTRICT_DATA_OWNER CHAR default '0'
	);
COMMENT ON COLUMN HPC_DATA_MANAGEMENT_CONFIGURATION.RESTRICT_DATA_OWNER IS 'Indicator if the data_owner metadata must be a registered (active) investigator in HPC_INVESTIGATOR. The value is standardized to "Last, First". Off by default.';
