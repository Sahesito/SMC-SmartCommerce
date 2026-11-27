# Bitácora de SmartCommerce

## Decisiones base
- 5 servicios de negocio que mapean los 16 dominios (identity, catalog, inventory, sales, payments) + eureka + gateway.
- Java 21, Spring Boot 4.0.x, Spring Cloud 2025.1.x, Maven multimódulo, PostgreSQL en Docker (puerto 5434).

## Pasos
- [x] Paso 1: esqueleto del repositorio
- [x] Paso 2: pom padre (Spring Boot 4.0.7, Spring Cloud 2025.1.2, Java 21)
- [x] Paso 3: módulo eureka-server + maven wrapper en la raíz
- [x] Paso 4: módulo api-gateway (compila, tests OK con JDK 21.0.9)
- Fix: JDK 21 (ms-21.0.9) en la terminal; @EnableEurekaServer y puerto 8761 en eureka-server
- [x] Paso 5: gateway configurado; PostgreSQL 17 en Docker (puerto 5434) verificado
- [x] Etapa 1 cerrada: Eureka (8761) y api-gateway (8080) funcionando y registrados; PostgreSQL 17 en Docker (5434)
- [x] Etapa 2.1 completa: identity-service con Flyway V1 y V2, entidades JPA y repositorios; Hibernate valida el esquema al arrancar. Test contextLoads desactivado hasta 2.3.
- [x] Etapa 2.2-A: Spring Security (API sin estado), JWT RS256 con claves temporales en desarrollo, endpoint JWKS, BCrypt y administrador inicial; JwtServiceTest (3 pruebas)
- [x] Etapa 2.2-B: login con bloqueo por intentos, refresh con rotación y detección de reutilización, logout y /api/auth/me; migración V3; AuthServiceTest (5 pruebas). Total 8 pruebas.
- [x] Etapa 2.3-B: pruebas de integración con PostgreSQL 17 en Docker (Testcontainers): 11 de aislamiento entre empresas y 4 de sesiones; elimina el contextLoads desactivado. 30 pruebas, 0 omitidas. Requieren Docker.
- [x] Etapa 2.4-A: usuarios y membresías por empresa, invariante de administrador mínimo, revocación de sesiones al cambiar permisos y cambio de contraseña; MemberServiceTest (7 pruebas). Total 37.
- [x] Etapa 2.5-A: el gateway valida el JWT (clave pública de identity-service, firma, vigencia y emisor) y enruta /api/auth/** y /api/companies/** por Eureka; solo login, refresh y logout son públicos.
- [x] Nota de evidencia del aislamiento multiempresa en docs/pruebas/.
- [x] Etapa 2.5-B: pruebas del gateway sin dependencias externas (8): rutas públicas, 401 sin token, token válido reenviado, firma ajena, emisor falso, vencido, manipulado y ruta inexistente; comprueban que los rechazos no llegan al servicio.
- [x] Etapa 2 cerrada: identity-service (login, JWT RS256, refresh con rotación, empresas, sucursales, usuarios y membresías con aislamiento por empresa) y gateway que valida el JWT y enruta. Pruebas unitarias, de integración (PostgreSQL en Docker) y del gateway en verde.
- [x] Etapa 3.0: librería platform-security (Caller, TenantGuard, ApiException, CallerProvider, ApiExceptionHandler, autoconfiguration); 5 pruebas unitarias.
- [x] Etapa 3.1: catalog-service (categorías y productos con aislamiento por empresa, paginación, SKU normalizado a mayúsculas); rutas del gateway actualizadas.
- [x] Etapa 3.1-B: pruebas de integración del catálogo (19): aislamiento entre empresas con comprobación en la base de datos, firma ajena, cajero sin escritura, SKU único por empresa y normalizado, categoría duplicada, paginación y validaciones.