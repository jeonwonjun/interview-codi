\getenv app_password DB_PASSWORD
CREATE ROLE codi LOGIN PASSWORD :'app_password';
ALTER DATABASE interview_codi OWNER TO codi;
