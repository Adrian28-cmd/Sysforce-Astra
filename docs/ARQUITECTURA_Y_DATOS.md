# Arquitectura y datos de Sysforce-Astra / WayraGo

## Tres flujos relacionados, con objetivos distintos

### 1. Experimento de la hackathon

`data/` contiene la muestra oficial GFS→WRF y terreno. `train/submission_notebook.ipynb` y `train/submission_pucp.py` reproducen dos variantes de envío: “Último Intento” y “Valles y Exposición”. Los checkpoints y la configuración están en `models/`. El proceso de entrenamiento/reproducción es externo a la instancia de API; no se entrena en el servidor.

El script espera datos con estas dimensiones: entradas GFS `X` de train `(2935, 17, 13, 4)`, objetivos WRF `Y` `(2935, 70, 35, 4)`, entradas test `(792, 17, 13, 4)`. La secuencia documenta variables `[RH, T, U, V]`, horas ordenadas y únicas en formato `YYYYMMDDHH`, y grilla estática con DEM/coordenadas. Para generar los CSV hace falta también `sample_submission.csv`. Consulta los READMEs de `data/`, `train/` y `models/` para dependencias y comandos.

### 2. Backend Sysforce

Expone resultados JSON por HTTPS y los recursos de grillas/terreno referidos por sus manifiestos. Carga un modelo ya entrenado y produce inferencias; su cometido es servir/presentar resultados, no entrenar. Para que la app muestre pronóstico real, un productor debe obtener datos GFS actuales, ejecutar la inferencia con el modelo compatible, publicar estimaciones y mapas vigentes, y retirar o caducar lo viejo. Ese productor periódico no está activo en el estado actual descrito por la documentación.

Los archivos de `app/` no deben confundirse con dicho productor. `gfs_forecast.py` consulta Open-Meteo como ejemplo de adquisición; `ejemplo_producto.py` es un ejemplo de interpolación/ajuste de elevación. Ninguno demuestra por sí solo una ejecución real del modelo de competencia dentro del pipeline productivo.

### 3. App WayraGo

Proyecto Android exportado desde Google AI Studio. Jetpack Compose presenta la información; Retrofit/OkHttp hace peticiones HTTPS y Moshi interpreta JSON. Las clases de integración están bajo `app/android/app/src/main/java/com/example/data/remote/`, `data/repository/` y `ui/state/`. La app obtiene salud, manifiesto, localidades, paquetes de localidad, último dato, avisos y manifiesto de mapa. Una localidad seleccionada puede mostrar latest/historial/avisos y consumir recursos cartográficos referidos por el servidor.

## Forma conceptual de las respuestas

El parser Android tolera algunas envolturas (`data`, `payload`, `result`, `package`) y variantes de nombres, pero el productor debe mantener un contrato coherente. Esquemas conceptuales ilustrativos (campos opcionales omitidos):

### Manifiesto

```json
{
  "backend_version": "api-version",
  "model_version": "model-id",
  "grid_version": "grid-id",
  "data_available": true,
  "valid_at": "2026120812",
  "expires_at": "2026-12-08T15:00:00Z",
  "is_demo": false,
  "quality": "published",
  "demo_window": {"active": false, "expires_at": null}
}
```

### Catálogo de localidades

```json
{
  "localities": [
    {
      "id": "locality-id",
      "name": "Nombre",
      "region": "Áncash",
      "latitude": -9.0,
      "longitude": -77.5,
      "elevation_m": 3000,
      "data_available": true,
      "valid_at": "2026120812",
      "model_version": "model-id",
      "grid_version": "grid-id"
    }
  ]
}
```

### Paquete de localidad (resumen)

```json
{
  "data_available": true,
  "locality": {"id": "locality-id", "name": "Nombre"},
  "latest_estimate": {
    "valid_at": "2026120812",
    "expires_at": "2026-12-08T15:00:00Z",
    "temp_c": 14.2,
    "humidity_percent": 61,
    "wind_kmh": 8.7,
    "wind_dir_deg": 345,
    "is_demo": false,
    "quality": "published",
    "model_version": "model-id",
    "grid_version": "grid-id"
  },
  "hourly_history": [],
  "daily_history": [],
  "alerts": []
}
```

Los ejemplos anteriores muestran nombres y tipos que la app interpreta; son esquemas, **no pronósticos ni datos publicados**. Verifica el serializer/productor actual al desplegar porque el parser flexible no sustituye una especificación versionada.

## Procedencia y estados

Mantén separados estos conceptos en el API y en pantalla:

| Campo | Significado |
| --- | --- |
| `is_demo` | Booleano explícito de que la información es sintética de prueba. |
| `quality` | Clasificación como `demo`, estimación u otro estado de calidad acordado. |
| `demo_label` | Metadato del servidor para reconocer el demo; la interfaz de WayraGo usa el texto corto “Datos de prueba”. |
| `data_available` | Hay un producto publicable para esa entidad/consulta. No basta con que el backend esté sano. |
| `valid_at` | Hora UTC a la que corresponden los valores/modelo. Formato horario del proyecto: `YYYYMMDDHH`. |
| `expires_at` | Fin de vigencia UTC en ISO 8601. La app purga el contenido de demo cuando caduca o la ventana se apaga. |
| `model_version` | Identidad inmutable o rastreable de los pesos/configuración usados. |
| `grid_version` | Identidad de la grilla/coordenadas/capas asociadas. |

La ausencia de un dato no debe reemplazarse con un valor ficticio. Si se devuelven avisos, cada elemento debe identificar al menos tipo/severidad, texto y período de vigencia, localidad/área y fuente. Si no hay avisos activos, `alerts` vacío es una respuesta válida.

## Unidades y grillas

- Localidad: coordenadas decimales, elevación en metros.
- Tiempo: UTC. La fecha efectiva del dato (`valid_at`) y la fecha de caducidad (`expires_at`) son diferentes.
- Resumen por localidad: temperatura °C, humedad relativa %, viento km/h y dirección en grados si existe.
- Tensor meteorológico del modelo/grilla: canales `[RH, T, U, V]`; `U/V` son componentes de viento en m/s. La temperatura del artefacto puede estar en K o °C: el manifiesto/configuración del modelo debe identificar cuál antes de convertirla para la app.
- Terreno: una capa de elevación en metros.
- El manifiesto del mapa define cobertura, dimensiones, capas, URL/referencia a recursos y versiones. El cliente no debe adivinar límites/unidades de assets si el manifiesto no los suministra.

## Calidad y validación

Un indicador de salud HTTP verifica el servicio. La calidad científica requiere comparar salidas con observaciones/targets reservados y reportar la métrica oficial de la competencia, intervalo, variable y hardware. El tiempo de inferencia, sin ese protocolo, no acredita precisión. No se registra en este repositorio un score de leaderboard que deba comunicarse como resultado confirmado.

