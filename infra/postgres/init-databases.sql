CREATE DATABASE binaq_lms;
CREATE DATABASE binaq_lxp;
CREATE DATABASE binaq_keycloak;
CREATE DATABASE binaq_analytics;

\c binaq_lms;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

\c binaq_lxp;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "vector";

\c binaq_analytics;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

