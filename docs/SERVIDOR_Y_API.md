# Servidor Sysforce y API usada por WayraGo

## Estado y responsabilidades

El backend público configurado en la app es `https://13.185.181.113`. La administración se hace mediante el alias SSH local `sysforce` (por ejemplo `ssh sysforce`); esa configuración y sus claves viven en la máquina del administrador y no en el repositorio.

El servidor ejecuta inferencia con un modelo ya preparado. **No se entrena el modelo en el servidor.** El flujo esperado es entrenar/reproducir fuera del host, versionar o transferir de forma controlada los artefactos aprobados y desplegarlos como versión del modelo. La sustitución del modelo no debe cambiar el contrato JSON que consume Android.

La instalación documentada usa una API FastAPI detrás de Nginx y HTTPS; Uvicorn sirve en `127.0.0.1:8000`. No publiques el puerto 8000. El firewall público permite 80/443 para web y 22 para SSH; limita SSH al rango administrativo cuando sea posible. Los certificados TLS y la renovación deben mantenerse en el servidor. La instancia usa una IP pública que puede cambiar; para una dirección estable configura una IP estática/reservada en el proveedor cloud o apunta un dominio controlado a ella y usa certificado TLS para ese dominio.

> **Límite operativo:** la ingesta programada de GFS y la tarea continua de inferencia/publicación de pronósticos reales no están activas en el despliegue documentado. Un `healthz` satisfactorio solo demuestra que responde el servicio HTTP. Sin datos vigentes, la app debe mostrar estado vacío/reintento y no inventar condiciones. El endpoint de readiness puede indicar que el flujo no está listo (`503`).

## Endpoints que consume la app

Todos son `GET` sobre HTTPS y no llevan secretos de cliente:

| Ruta | Uso |
| --- | --- |
| `/healthz` | Comprueba que el proceso de API responde. No garantiza disponibilidad de pronósticos. |
| `/v1/manifest` | Estado global: disponibilidad de datos, demo activa/vencimiento, versiones de backend/modelo/grilla y hora de validez. |
| `/v1/localities?limit=500` | Catálogo de localidades con coordenadas, elevación, disponibilidad y opcionalmente valores actuales/versiones. |
| `/v1/localities/{id}/package` | Paquete para una localidad: metadatos, estimación más reciente, historial horario/diario, avisos y manifiesto de mapa si existen. |
| `/v1/localities/{id}/latest` | Estimación más reciente de la localidad. |
| `/v1/localities/{id}/alerts` | Avisos meteorológicos activos publicados para la localidad; puede ser una lista vacía. |
| `/v1/maps/latest/manifest` | Describe la grilla/mapa vigente, cobertura, capas, versiones y referencias a recursos. |

El servicio Android también puede solicitar las URL de recursos indicadas por el manifiesto (`.npz`/recursos binarios o JSON), con `If-None-Match` para descargas condicionales cuando corresponde. La estructura exacta de las capas depende del manifiesto publicado.

### Semántica de respuestas

- `data_available: false` o HTTP `404` con `detail.code: "NO_PUBLISHED_DATA"`: no hay datos publicados para esa consulta.
- `is_demo: true`, `quality: "demo"`, `demo_window.active: true` o un `demo_label` señalan datos sintéticos. La interfaz debe presentar una etiqueta breve, **“Datos de prueba”**.
- `valid_at` indica la hora de validez del dato, no la hora en que el usuario lo descargó. Los datos vencidos no deben mostrarse como actuales.
- `expires_at` indica el vencimiento; `model_version` y `grid_version` permiten identificar el artefacto y malla que generaron la salida.
- `alerts: []` significa que no se han publicado avisos activos; no es un error del cliente.
- Los errores HTTP deben conservar estado/código y detalle, sin convertir fallos de red en temperaturas de respaldo.

## Formatos y unidades

- Respuestas de API: JSON UTF-8.
- `valid_at` horario del modelo: UTC como `YYYYMMDDHH`, por ejemplo `2026120812` (ejemplo de formato, no dato publicado).
- `expires_at`: fecha ISO 8601 con zona horaria, preferiblemente UTC, por ejemplo `2026-12-08T15:00:00Z`.
- Coordenadas: latitud/longitud en grados decimales; elevación en metros.
- Temperatura: °C; humedad relativa: %; velocidad de viento en la API de localidad: km/h; dirección: grados (0–360) y opcionalmente etiqueta cardinal.
- Para grillas meteorológicas binarias de cuatro canales, el cliente Android documenta el orden `[RH, T, U, V]`; humedad relativa, temperatura (K o °C según metadatos del artefacto) y componentes de viento U/V en m/s. La grilla de terreno contiene elevación en metros. El productor debe declarar unidades/convenciones; no inferirlas solo del nombre del campo.

## Activar los datos sintéticos de prueba (3 horas)

Desde un equipo que ya tenga configurado `ssh sysforce` y permisos `sudo`:

```bash
ssh sysforce "sudo systemctl start sysforce-demo-window.service && sudo systemctl status sysforce-demo-window.service --no-pager"
```

Al iniciarse, el servicio publica localidades de prueba de la Cordillera Blanca (incluyendo Huaraz, Yungay y Caraz, de acuerdo con la configuración instalada), refresca los datos sintéticos durante la ventana y la cierra automáticamente a las tres horas. La app debe actualizar datos para verlos. La etiqueta visible es **“Datos de prueba”**.

Comprobar estado y registros:

```bash
ssh sysforce "sudo systemctl status sysforce-demo-window.service --no-pager"
ssh sysforce "sudo journalctl -u sysforce-demo-window.service -n 100 --no-pager"
```

Detener antes de que venza:

```bash
ssh sysforce "sudo systemctl stop sysforce-demo-window.service"
```

La rutina de apagado elimina las filas/archivos temporales de la sesión demo. Verifica el manifiesto después de detener o vencer para confirmar que `demo_window.active` es falso. No uses datos de demo para validar precisión científica, puntaje de competencia ni decisiones meteorológicas reales.

## Comprobación desde el cliente

Desde una máquina con `curl`:

```bash
curl -fsS https://13.185.181.113/healthz
curl -fsS https://13.185.181.113/v1/manifest
curl -fsS 'https://13.185.181.113/v1/localities?limit=500'
curl -fsS https://13.185.181.113/v1/maps/latest/manifest
```

Para una localidad cuyo identificador se obtiene de la respuesta anterior:

```bash
curl -i 'https://13.185.181.113/v1/localities/ID/package'
curl -i 'https://13.185.181.113/v1/localities/ID/alerts'
```

Interpreta `ID` como el valor real devuelto por el catálogo, no como texto literal. No compartas salidas que contengan datos operativos sensibles.

### Diagnóstico rápido

| Síntoma | Qué comprobar |
| --- | --- |
| `/healthz` no responde | DNS/IP, reglas de entrada 80/443, Nginx, certificado y servicio API. |
| Salud responde, lista vacía | `/v1/manifest`, catálogo y proceso de publicación; la salud HTTP no implica datos. |
| `NO_PUBLISHED_DATA` | No existe paquete vigente; comprobar demo o flujo real de ingesta/publicación. |
| Lista de avisos vacía | No hay avisos activos publicados para esa localidad. |
| `/readyz` 503 | La ruta de publicación/modelo no está lista; revisar dependencias/datos del productor. |
| Android falla, pero `curl` funciona | Revisa URL compilada, certificado confiable del dispositivo, conectividad y hora del teléfono. |

## Incorporar una nueva versión del modelo

1. Entrena y valida fuera del servidor con los datos permitidos; guarda métricas, configuración, fecha y hash de los artefactos.
2. Comprueba que la firma de entrada/salida, canales, unidades, malla y formato de los endpoints no cambian.
3. Copia únicamente los pesos/configuración requeridos mediante un canal administrativo seguro. Mantén copia de la versión anterior para rollback.
4. Configura la versión en el backend, reinicia el servicio de inferencia y comprueba salud, readiness, logs y una inferencia controlada.
5. Publica solo salidas con `model_version`, `grid_version`, `valid_at`, procedencia y política de expiración correctos.

El usuario que realiza el despliegue debe seguir los procedimientos concretos de la instancia y confirmar la ruta real de los artefactos instalados. No ejecutes entrenamiento en CPU/RAM del servidor como parte de este procedimiento.

## Seguridad

- Conserva SSH y sudo solo para administradores; usa claves SSH, deshabilita contraseñas si la configuración lo permite y restringe IP de origen.
- Mantén privados `.env`, llaves, tokens, keystores y volcados con credenciales. Nunca los agregues a Git.
- No incluyas autenticación administrativa ni secretos en el APK. El tráfico de la app es público/solo lectura por HTTPS.
- Usa TLS con nombre de host válido y rotación/renovación del certificado; una IP cambiante es una razón para preferir dominio e IP reservada.
- Mantén Nginx como único punto público del API y no abras el puerto interno de Uvicorn.

