-- EXPLICIT TEST DATA ONLY. Never install as a production migration.
INSERT INTO devices(device_id,location,firmware_version) VALUES('AIRSENSE-001','SIMULATOR','simulator-1.0.0');
INSERT INTO acquisition_profiles(profile_id,device_id,kind,chip_model,mode,resolution_bits,gas_usable_min_mv,gas_usable_max_mv,dust_usable_min_mv,dust_usable_max_mv,definition)
VALUES('simulator-s3-001','AIRSENSE-001','SIMULATOR','ESP32-S3','ONESHOT',12,150,3000,150,3000,
'{"profileId":"simulator-s3-001","kind":"SIMULATOR","chipModel":"ESP32-S3","mode":"ONESHOT","resolutionBits":12,"gasUsableMinMv":150,"gasUsableMaxMv":3000,"dustUsableMinMv":150,"dustUsableMaxMv":3000}');
INSERT INTO device_boot_profiles(device_id,boot_id,profile_id,location_snapshot) VALUES('AIRSENSE-001','b7f3a901','simulator-s3-001','SIMULATOR');
INSERT INTO calibrations(calibration_id,device_id,profile_id,sensor,method,definition,evidence_reference)
VALUES('dust-fit-001','AIRSENSE-001','simulator-s3-001','dust','synthetic-linear',
'{"equation":"linear-adc-mv","slope":0.1,"intercept":-63.5,"minMv":635,"maxMv":3000,"maxUgM3":236.5}',
'Synthetic software fixture; not a measured conversion');
INSERT INTO calibrations(calibration_id,device_id,profile_id,sensor,method,definition,evidence_reference)
VALUES('gp2y-bench-v1','AIRSENSE-001','simulator-s3-001','dust','sharp-datasheet-linear',
'{"equation":"linear-adc-mv","slope":0.2,"intercept":-130.0,"minMv":650,"maxMv":3000,"maxUgM3":470.0}',
'Bench clean-air baseline with Sharp GP2Y1010AU0F datasheet slope (0.5 V / 0.1 mg/m3)');
INSERT INTO thresholds(id,device_id,parameter,unit,calibration_id,profile_id,direction,warning_high,alert_high,recovery_high,enabled) VALUES
('co2-rule-001','AIRSENSE-001','co2Ppm','ppm',NULL,NULL,'UPPER',1000,1500,900,true),
('temperature-rule-001','AIRSENSE-001','temperatureC','degC',NULL,NULL,'UPPER',30,35,29,true),
('humidity-rule-001','AIRSENSE-001','humidityPct','%RH',NULL,NULL,'UPPER',70,80,65,true),
('dust-rule-001','AIRSENSE-001','dustEstimateUgM3','ug/m3','gp2y-bench-v1',NULL,'UPPER',35,55,25,true);
