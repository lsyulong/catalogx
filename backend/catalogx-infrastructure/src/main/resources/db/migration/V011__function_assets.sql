ALTER TABLE cx_asset DROP CONSTRAINT cx_asset_kind_check;
ALTER TABLE cx_asset ADD CONSTRAINT cx_asset_kind_check CHECK(kind IN ('TABLE','VIEW','FILESET','TOPIC','MODEL','FUNCTION'));
