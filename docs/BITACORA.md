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
- [x] 3.2-A `inventory-service` (puerto 8084): stock por sucursal, libro de movimientos de solo agregado, idempotencia, validación de producto y sucursal por REST. (Pruebas unitarias esperadas: 12; completar tras ejecutar. Prueba manual por el gateway: pendiente de confirmar.)
- [x] 3.2-B Pruebas de integración y de concurrencia del inventario.
- [x] 3.3 Ruta del gateway para inventario y verificación de punta a punta.
- [x] 3.4 Evidencia de concurrencia: línea base de varias rondas (ingenua frente a atómica) y nota `docs/pruebas/concurrencia-inventario.md`.
- [x] 4.1 inventory-service: salida múltiple atómica (`POST /inventory/issues`) con líneas sumadas y ordenadas por producto contra interbloqueos, clave de idempotencia por lote y migración V2 (`batch_key`). Corrige un defecto de la 3.2-A: una salida con la misma clave en paralelo y stock justo podía devolver 409 en lugar del resultado original.
- [x] 4.1 (cerrada) Opción A: CASHIER y STORE_MANAGER pueden usar `/issues`; `/movements` sigue reservado a quienes administran el stock. Suite de inventory: 56.
- [x] 4.2-A `sales-service` (puerto 8085): verificado por el gateway (precio, venta confirmada, reintento idempotente por clave, rechazo por stock).
- [x] 4.2-B / 4.4 Pruebas de integración y de inyección de fallos de ventas (29): redondeo y precio copiado, rechazo por stock, pedido perdido, respuesta perdida después de aplicar, reintentos y confirmaciones simultáneas, 40 ventas por la última unidad, clientes REST. Total del módulo: 41. Pendiente: anulación (VOIDED) y una prueba con los dos servicios reales.
- [x] 4.3-A inventory-service: devoluciones (`POST /inventory/returns`) con tipo `RETURN` en el libro (migración V3), idempotencia por lote y reservadas a COMPANY_ADMIN, OPERATIONS_MANAGER, WAREHOUSE_KEEPER y STORE_MANAGER. Suite del módulo: 66.
- [x] 4.3-B sales-service: anulación (`POST /sales/{id}/void`) con estados VOID_PENDING y VOIDED (migración V2); la devolución usa la clave `void-{id}` y es recuperable ante pedido o respuesta perdidos; un rechazo definitivo devuelve la venta a CONFIRMED. Suite del módulo: 57.
- [x] 5.0 Versión única de Spring Cloud en el pom raíz (quitadas las copias de eureka-server y api-gateway).
- [x] 5.1 Docker: Dockerfile multietapa (una sola compilación para los seis servicios), `infra/docker-compose.full.yml` con PostgreSQL 17 (roles y esquemas creados por script), comprobaciones de salud y solo el gateway y Eureka publicados. Entorno separado del de desarrollo.

### Decisiones de diseño
- D1: librería compartida de seguridad (reglas de aislamiento escritas y probadas una sola vez).
- D2: el catálogo no guarda precios; irán en un servicio propio.
- D3: cantidades como `numeric(14,3)`.
- D4: salidas con una sola sentencia atómica (`UPDATE ... WHERE quantity >= n`), entradas con `INSERT ... ON CONFLICT`, libro de movimientos de solo agregado (trigger que rechaza UPDATE y DELETE), idempotencia con clave única por empresa. El servicio usa JDBC directo, sin JPA.
- D5: producto y sucursal se validan por REST síncrono con tiempos máximos; si el servicio de referencia no responde, la operación falla con 503 (falla cerrada).
- Reglas de escritura del inventario: COMPANY_ADMIN, OPERATIONS_MANAGER, WAREHOUSE_KEEPER y administrador de plataforma. Lectura: cualquier miembro de la empresa. Entrada a un producto inactivo: 409. Salida de un producto inactivo: permitida.

### Incidencias y lecciones
- `platform-security` tenía un `application.properties` con `spring.application.name=platform-security`. Al estar en el classpath de `catalog-service`, hacía que se registrara en Eureka con ese nombre y el gateway respondiera 503. Solución: borrarlo. Una librería no debe llevar archivos de configuración de aplicación ni clase `@SpringBootApplication`.
- El asistente de IntelliJ dejó `-Dspring.profiles.active=.` por tener un punto en el campo "Active profiles". Solución: dejar el campo vacío.
- `catalog-service` heredó del asistente una versión propia de Spring Cloud (`2026.0.0-SNAPSHOT`) con un repositorio de SNAPSHOTs, mientras el pom raíz tenía 2025.1.2 y eureka-server y api-gateway 2025.1.4 por su cuenta. El verificador de compatibilidad lo señalaba y se había apagado, ocultando el problema. Solución: una sola versión (2025.1.4) en el pom raíz, sin copias en los módulos, sin repositorios SNAPSHOT y con el verificador activo.
- Los 503 iniciales parecían un problema de hostname, pero eran el nombre de aplicación incorrecto. Ajustes probados en el camino (`prefer-ip-address`, `ip-address`, `loadbalancer.cache.enabled: false`, `loadbalancer.eureka`) no eran necesarios; se revisarán y se quitarán los que no hagan falta.
- Docker Desktop apagado hace fallar tanto el arranque de los servicios (PostgreSQL no disponible) como las pruebas con Testcontainers.
- `catalog-service` seguía con su propia versión de Spring Cloud (`2026.0.0-SNAPSHOT`, tras un repositorio de SNAPSHOTs) mientras los demás módulos resolvían 5.0.4; `dependency:tree` lo detectó. Solución: una sola versión en el pom raíz, sin repositorios SNAPSHOT y con el verificador de compatibilidad activo.

### Deuda técnica abierta
- `SecurityConfig` duplicada en catalog e inventory (y variante propia en identity): subirla a `platform-security`.
- identity-service mantiene sus propias copias de Caller, TenantGuard y ApiException: migrarlo a la librería.
- Las restricciones por sucursal todavía no se aplican en los endpoints; hoy se valida a nivel de empresa.
- Pruebas de integración dependen de Docker.