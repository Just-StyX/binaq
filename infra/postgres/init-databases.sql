CREATE DATABASE binaq_lms;
CREATE DATABASE binaq_lxp;
CREATE DATABASE binaq_keycloak;

\c binaq_lms;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

\c binaq_lxp;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "vector";
