# Evidencia: consistencia entre ventas e inventario

- **Fecha de ejecución:** <fecha>
- **Entorno:** Windows, JDK 21.0.9, Spring Boot 4.0.7, PostgreSQL 17 en Docker (Testcontainers), una sola máquina
- **Comando:** `.\mvnw -pl services/sales-service -am test`
- **Resultado de la suite de sales-service:** <línea "Tests run: ..." de tu salida>

## Propiedades a demostrar

1. Una venta nunca se confirma sin que el stock se haya descontado, y el descuento nunca queda sin una venta que pueda confirmarse.
2. Reintentar (por el cliente o por el sistema) no duplica ni la venta ni el descuento.
3. Si algo falla en la ventana entre "inventario descontó" y "la venta lo registró", el sistema converge a un estado correcto al reintentar.
4. Con stock limitado y muchas ventas simultáneas, se confirman exactamente las que el stock permite.
5. El precio queda copiado en la línea y el total sigue una regla de redondeo fija.

## Diseño bajo prueba

- La venta se guarda primero como `PENDING` y después se pide a inventario una salida múltiple atómica con la clave `sale-{id de la venta}`.
- Resultado de inventario: 2xx confirma; cualquier 4xx rechaza (con el motivo); 5xx, caída o tiempo agotado deja la venta `PENDING`.
- La venta tiene su propia clave de idempotencia del cliente, única por empresa.
- Los cambios de estado solo afectan a ventas `PENDING` (actualización condicional).
- Importes: cada línea a 2 decimales (HALF_UP) y el total es la suma de las líneas redondeadas.

## Escenarios con la base de datos real (inventario simulado con fallos inyectados)

| # | Escenario | Qué se verifica |
|---|---|---|
| 1 | Venta de dos líneas con redondeo; cambio de precio posterior | total 21.77 (0.505 x 3.50 = 1.77 y 2 x 10.00); el precio de la venta no cambia |
| 2 | Stock insuficiente | venta `REJECTED` con su motivo; stock intacto; la venta queda registrada |
| 3 | El pedido se pierde antes de llegar | venta `PENDING` y stock intacto; al confirmar pasa a `CONFIRMED` con un solo descuento |
| 4 | Inventario aplica pero la respuesta se pierde | venta `PENDING` con el stock ya descontado; al confirmar pasa a `CONFIRMED` sin segundo descuento (2 llamadas, 1 lote aplicado) |
| 5 | Reintento con la misma clave del cliente | misma venta; una sola fila |
| 6 | 40 ventas simultáneas de la última unidad | 1 confirmada, 39 rechazadas; stock 0; las 40 registradas |
| 7 | 30 reintentos en paralelo de la misma venta | una venta, un descuento, todas las respuestas `CONFIRMED` |
| 8 | 20 confirmaciones simultáneas de una venta pendiente | un solo descuento; todas `CONFIRMED` |
| 9 | Producto sin precio | 409; ni venta ni llamada a inventario |

Por HTTP con JWT real: códigos 201 (confirmada), 200 (reintento), 202 (pendiente) y 409 (rechazada); 401 sin token o con firma ajena; 403 para un auditor que intenta vender; 404 ante una empresa ajena; 400 ante datos inválidos; solo el administrador fija precios.

## Limitaciones conocidas

- El inventario es un doble de prueba: atómico e idempotente como el real, pero la integración con el servicio real no está probada aquí. La atomicidad real del stock se prueba en `inventory-service`.
- Los fallos inyectados modelan pedido perdido y respuesta perdida; no cubren otros modos de fallo de red.
- La ventana entre "inventario descontó" y "la venta lo registró" existe por diseño: la venta queda `PENDING` hasta reintentar. El diseño la hace recuperable, no inexistente.
- Una sola instancia de `sales-service`; una sola máquina.
- Si inventario cae, no se confirman ventas (dependencia síncrona).
- Las anulaciones todavía no existen.

## Cómo reproducir

1. Docker Desktop encendido.
2. `.\mvnw -pl services/sales-service -am test`