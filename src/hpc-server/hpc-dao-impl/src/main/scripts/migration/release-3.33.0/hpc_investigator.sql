--
-- hpc_investigator.sql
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

-- HPC_INVESTIGATOR
ALTER TABLE HPC_INVESTIGATOR add (
	ACTIVE CHAR(1) default '1' not null
	);
COMMENT ON COLUMN HPC_INVESTIGATOR.ACTIVE IS 'Indicator if the investigator is active (still with NCI). Inactive investigators cannot be set as a data_owner. Set manually.';
