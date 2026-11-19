# Evidencia: aislamiento multiempresa del identity-service

- **Fecha de ejecución:** 2026-11-16
- **Entorno:** Windows, JDK 21.0.9, Spring Boot 4.0.7, PostgreSQL 17 en Docker (Testcontainers)
- **Comando:** `.\mvnw -pl services/identity-service -am test`
- **Resultado:** Tests run: 50, Failures: 0, Errors: 0, Skipped: <completar>
- **Datos:** sintéticos, generados en cada ejecución

## Escenarios que intentan cruzar los límites de una empresa

| # | Intento | Resultado esperado y verificado |
|---|---|---|
| 1 | Listar sucursales de otra empresa | 404 |
| 2 | Leer los datos de otra empresa | 404 |
| 3 | Leer una sucursal ajena por la ruta de la empresa ajena y por la propia | 404 |
| 4 | Crear o modificar una sucursal ajena | 404 y la base de datos sin cambios |
| 5 | Listar empresas siendo administrador de una sola | solo aparece la propia |
| 6 | Escribir con un rol sin permiso (cajero) | 403 |
| 7 | Crear una empresa sin ser administrador de plataforma | 403 |
| 8 | Llamar sin token o con un token inválido | 401 |
| 9 | Token con el tenant_id alterado a mano | 401 (firma inválida) |
| 10 | Iniciar sesión indicando una empresa a la que no pertenece | 403 |
| 11 | Crear un usuario en otra empresa | 404 y usuario no creado |
| 12 | Asignar a un usuario una sucursal de otra empresa | 404 y usuario no creado |
| 13 | Listar usuarios | solo los de la propia empresa |
| 14 | Modificar la membresía de otra empresa (por dos rutas) | 404 y la base de datos sin cambios |

Además, las pruebas unitarias comprueban con `verifyNoInteractions` que una petición a una empresa ajena
ni siquiera llega a la capa de datos.

## Limitaciones conocidas

- El access token vive 15 minutos: un cambio de rol o una baja se aplican por completo al próximo refresh.
- En desarrollo, las claves RSA son temporales (cambian al reiniciar el servicio).
- Las restricciones por sucursal todavía no se aplican en los endpoints; hoy se valida a nivel de empresa.
- La contraseña inicial de un usuario la define quien lo crea, hasta que exista el flujo de invitación.
- Un correo ya registrado responde 409, lo que permite saber si existe en la plataforma.
- Dos renovaciones simultáneas con el mismo refresh token pueden interpretarse como reutilización.
- Las pruebas de integración requieren Docker.
## Gateway (puerto 8080)

Pruebas sin dependencias externas, con un servicio falso que cuenta las llamadas que recibe:

| Intento | Resultado | ¿Llegó al servicio? |
|---|---|---|
| POST a login, refresh y logout sin token | 200 | sí |
| Rutas protegidas sin token (y GET al login) | 401 | no |
| Token válido | 200, cabecera Authorization reenviada intacta | sí |
| Token firmado con otra clave (mismo kid) | 401 | no |
| Token de otro emisor | 401 | no |
| Token vencido | 401 | no |
| Token con el contenido alterado | 401 | no |
| Ruta inexistente con token válido | 404 | no |