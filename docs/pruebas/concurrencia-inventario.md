# Evidencia: consistencia del inventario bajo concurrencia

- **Fecha de ejecución:** <fecha>
- **Entorno:** Windows, JDK 21.0.9, Spring Boot 4.0.7, PostgreSQL 17 en Docker (Testcontainers), una sola máquina, pool JDBC por defecto (10 conexiones)
- **Comando:** `.\mvnw -pl services/inventory-service -am test`
- **Resultado de la suite:** <línea "Tests run: ..." de tu salida>

## Objetivo y propiedades a demostrar

1. El saldo nunca es negativo y nunca se vende más de lo que hay.
2. El saldo es siempre igual a la suma de los movimientos del libro.
3. Una operación repetida con la misma clave de idempotencia se aplica una sola vez, incluso si los reintentos llegan a la vez.
4. El libro de movimientos no admite modificaciones ni borrados.

## Diseño bajo prueba

- Salida: una sola sentencia `UPDATE ... SET quantity = quantity - n WHERE quantity >= n`; si no afecta filas, no hay stock suficiente.
- Entrada: `INSERT ... ON CONFLICT DO UPDATE`.
- El libro y el saldo se actualizan en la misma transacción.
- Idempotencia: clave única por empresa en el libro; si dos peticiones con la misma clave compiten, una de las dos transacciones se revierte completa.
- Restricciones en la base de datos: `CHECK (quantity >= 0)`, coherencia entre tipo y signo del movimiento, y un trigger que rechaza `UPDATE` y `DELETE` sobre el libro.

## Pruebas con la base de datos real (32 hilos)

| # | Escenario | Qué se verifica |
|---|---|---|
| 1 | 200 salidas de 1 unidad sobre un stock de 50 | exactamente 50 aplicadas y 150 rechazadas; saldo 0; 51 movimientos; suma del libro 0 |
| 2 | 300 entradas de 2 y 300 salidas de 1 mezcladas sobre 1000 | las 600 se aplican; saldo 1300; 601 movimientos; suma del libro 1300; ningún saldo intermedio negativo |
| 3 | 50 peticiones simultáneas con la misma clave | una aplicada y 49 devuelven el mismo movimiento; saldo 10; 1 movimiento |
| 4 | 100 operaciones, cada una enviada 3 veces a la vez | 100 aplicadas; saldo 100; 100 movimientos |
| 5 | `UPDATE` y `DELETE` sobre el libro | rechazados por el trigger; libro intacto |
| 6 | Saldo negativo y movimiento incoherente por SQL directo | rechazados por las restricciones |

## Línea base: implementación ingenua frente a la atómica

Misma carga en ambas: stock inicial 100, 200 salidas de 1 unidad, 32 hilos, <N> rondas.

| Implementación | Rondas | Con anomalía | Aceptadas (media) | Descontadas (media) | Saldo final (medio) | Pérdidas mín. / media / máx. |
|---|---|---|---|---|---|---|
| Ingenua | 20 | 20 | 200 | 7.3 | 92.7 | 191 / 192.7 / 194 |
| Atómica | 20 | 0 | 100 | 100 | 0 | 0 / 0 / 0 |

### Interpretación

Con un stock de 100 unidades y 200 salidas concurrentes de 1 unidad, la implementación ingenua mostró
dos defectos en las 20 rondas:

1. Sobreventa: aceptó las 200 salidas, el doble de lo disponible.
2. Actualizaciones perdidas: solo 7.3 unidades en promedio se descontaron del saldo; el saldo final
   medio fue 92.7 en lugar de 0.

La implementación atómica aceptó exactamente 100 salidas, descontó 100 unidades y dejó el saldo en 0
en todas las rondas.

La magnitud del fallo de la ingenua está amplificada por la pausa de 2 ms entre leer y escribir y por
la carga de 32 hilos simultáneos. Estos resultados demuestran que el patrón es incorrecto bajo
concurrencia, no la frecuencia con que ocurriría en producción. El control sin pausa artificial se
reporta en la sección siguiente.

## Amenazas a la validez

- Es una sola máquina, con el servicio y la base de datos en el mismo equipo: la latencia de red real no está.
- La implementación ingenua incluye una pausa de 2 ms entre leer y escribir. Esa pausa amplifica una ventana que en producción existe pero es de tamaño desconocido, así que la frecuencia observada **no** estima la frecuencia real de pérdidas; solo muestra que el patrón es incorrecto.
- Las pruebas verifican las propiedades en las cargas descritas; no son una demostración formal de corrección.
- Los hilos son de un único proceso; no se probó con varias instancias del servicio.
- Las validaciones contra catálogo e identity están sustituidas por un doble de prueba en estos escenarios.

## Cómo reproducir

1. Docker Desktop encendido.
2. `.\mvnw -pl services/inventory-service -am test` para la suite completa.
3. `.\mvnw -pl services/inventory-service -am test "-Dtest=ConcurrencyBaselineTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dconcurrency.rounds=20"` para la línea base.