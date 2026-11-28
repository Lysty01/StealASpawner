-- Integration test only: a migration unknown to the plugin (simulates a downgrade).
CREATE TABLE sas_it_future (id INT PRIMARY KEY) ENGINE = InnoDB;
