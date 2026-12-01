-- The upgrade fixture deliberately exercises comments and PostgreSQL function bodies.
CREATE TABLE upgrade_marker (id INT PRIMARY KEY);
CREATE FUNCTION upgrade_test_value() RETURNS INT AS $$
BEGIN
    RETURN 42;
END;
$$ LANGUAGE plpgsql;
INSERT INTO upgrade_marker VALUES (upgrade_test_value());
