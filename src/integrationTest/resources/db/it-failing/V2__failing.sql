-- Integration test only: a migration that fails after an implicitly committed DDL statement.
CREATE TABLE sas_it_partial (id INT PRIMARY KEY) ENGINE = InnoDB;
INSERT INTO sas_it_table_that_does_not_exist (id) VALUES (1);
