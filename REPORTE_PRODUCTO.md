# Reporte del producto · [Nombre del equipo]

> **Plantilla.** Copia este archivo a la raíz del repositorio de tu equipo y responde cada sección. Sé breve y concreto: 1 a 2 párrafos por pregunta, con números donde puedas. El jurado lo lee durante la preselección.

**Integrantes:** Briceño Cabello, Cristhian Javier; Vilcas Pilco, Adrián; Villanueva Calderón, Jostin Daniel.  
**Producto:** [link al aplicativo o "se ejecuta en local, ver README"]
**Video pitch:** [link]

---

## 1. ¿Qué modelo o arquitectura usaron?

Describe tu modelo de downscaling: arquitectura (por ejemplo, CNN, U-Net, ConvLSTM, transformer), qué entradas usa (horas del GFS, relieve, variables extra creadas a partir de la data oficial), la función de pérdida y cómo validaste (qué corte temporal).

Utilizamos un ensamble híbrido de downscaling denominado **Último Intento**, que transforma campos meteorológicos GFS de aproximadamente 27 km (17 × 13) en campos de 3 km (70 × 35), tomando como objetivo los datos WRF oficiales. Predice humedad relativa (RH), temperatura (T) y las componentes del viento (U y V). Combina una CNN de refinamiento espacial, una red de ciclo diario, una red recurrente condicionada por el relieve, modelos LightGBM, regresiones, climatologías y ramas Kernel Ridge. Emplea información meteorológica temporal, coordenadas, elevación del DEM y características derivadas de los datos oficiales.

Las ramas neuronales utilizan pérdidas cuadráticas ponderadas: error de refinamiento espacial, error de campo y de detalle en la red de ciclo diario, y error por variable y tiempo en la red recurrente. El entrenamiento utiliza las 2 935 horas oficiales disponibles entre febrero y junio de 2024; la selección y validación emplean bloques temporales, entre ellos 10–23 de abril, 1–15 y 16–31 de mayo, y 1–15 y 16–30 de junio, sin partición aleatoria de las horas para validar. El entrenamiento reproducible se encuentra en `train/submission_notebook.ipynb` y `train/submission_pucp.py`.

| | |
|---|---|
| Arquitectura | Ensamble híbrido Último Intento: CNN, red de ciclo diario, red recurrente condicionada por el relieve, LightGBM y ramas estadísticas. |
| Parámetros / tamaño de los pesos | 3 checkpoints PyTorch (~0,62 MB) y 8 modelos LightGBM (~15,33 MB): ~15,95 MB en archivos de pesos y árboles, sin contar configuración ni componentes estadísticos reconstruidos. Número total de parámetros: no se dispone del dato. |
| Score en el leaderboard público | **0.50582** |
| Score en tu validación local | No se dispone del dato consolidado de la variante final. |
| Tiempo de inferencia (24 horas de pronóstico) y hardware | No se dispone del dato. |

## 2. ¿Para quién es y qué problema le resuelve?

¿Quién es tu usuario concreto (agricultor, guía de montaña, municipalidad…)? ¿Qué decisión/accion/etc toma hoy sin buena información y qué decide/toma/etc distinto con tu producto?

WayraGo está dirigido a los agricultores de la Cordillera Blanca, en Áncash, que deben decidir cuándo regar, proteger sus cultivos frente a posibles heladas o realizar labores agrícolas expuestas al viento. Los pronósticos de baja resolución espacial pueden ocultar diferencias meteorológicas relevantes entre valles y zonas de distinta altitud.

Con WayraGo, el agricultor puede consultar el pronóstico de su localidad, identificar condiciones adversas y anticipar medidas de protección o reprogramar sus actividades. La aplicación convierte los campos meteorológicos en información localizada y comprensible, sin exigir que el usuario interprete directamente matrices o archivos científicos.

## 3. ¿Cuál es la propuesta de valor del producto?

En una o dos frases: qué gana el usuario al usar tu producto. Si puedes, cuantifícalo (tiempo, dinero, riesgo evitado, alcance).

El nombre **WayraGo** combina el quechua *wayra* (viento, aire o brisa), un concepto significativo en las zonas altoandinas, con el inglés *go* (ir, avanzar o ponerse en marcha). En conjunto, expresa la idea de avanzar y actuar según las condiciones meteorológicas. Esta identidad vincula el contexto cultural de la Cordillera Blanca con una herramienta digital orientada a la toma de decisiones agrícolas oportunas.

WayraGo ofrece a los agricultores pronósticos localizados, mapas y alertas meteorológicas para anticipar riesgos y planificar sus labores, con una resolución espacial de 3 km frente a los aproximadamente 27 km del GFS (nueve veces más fina en distancia lineal nominal). Busca reducir la exposición a pérdidas agrícolas mediante decisiones oportunas; todavía no se dispone de una medición del ahorro económico o del riesgo efectivamente evitado.

**Wari, compañero meteorológico del agricultor.** Wari es una vicuña joven, mascota de WayraGo, que refuerza su identidad altoandina. Su concepto visual combina un estilo amigable y limpio, trazos firmes y alto contraste para facilitar la lectura en pantallas pequeñas y con poca luz. Emplea tonos canela y tierra, azules de altura, verdes de valle y naranjas o amarillos para alertas, junto con un chullo y un poncho con motivos textiles sutiles de Áncash.

Su diseño contempla expresiones contextuales: abrigada ante frío o helada; inclinada o sujetando su sombrero ante viento; con sombrero y gesto atento ante sol o secano; y con poncho impermeable y actitud de precaución ante lluvia o condiciones de ruta. Estas representaciones forman parte del concepto de diseño y no implican que todas estén implementadas ni que el modelo prediga precipitación directamente.

## 4. ¿Por qué tu producto es diferente a algo usual?

¿Qué lo distingue de una app de clima común o de un mapa con el pronóstico? ¿Qué hace que el usuario lo prefiera?

A diferencia de una aplicación meteorológica generalista que presenta un pronóstico agregado, WayraGo está diseñado para la geografía de la Cordillera Blanca y utiliza un modelo que incorpora el relieve y la evolución temporal del clima para estimar variaciones locales. Su enfoque no consiste únicamente en mostrar un mapa interpolado, sino en aprender la relación entre los campos GFS y WRF a partir de los datos oficiales.

La aplicación Android integra selección de localidades, ubicación por GPS, lugares guardados, alertas, mapas por variable, historial y descarga de información. Estas funciones acercan el pronóstico al contexto cotidiano del agricultor y permiten consultar información previamente almacenada cuando la conectividad es limitada, siempre considerando su fecha de actualización.

Otro diferenciador es Wari, que busca traducir información meteorológica y estados de la aplicación en señales visuales cercanas al agricultor. La combinación de identidad cultural, comunicación visual y lenguaje accesible pretende favorecer la comprensión de alertas y la adopción tecnológica; su impacto en usuarios aún requiere validación.

## 5. ¿Cómo usa el producto la salida de tu modelo?

Explica el flujo de punta a punta: de dónde sale el GFS, cómo pasa por tu modelo y qué hace el producto con los mapas de 3 km. Si agregaste otras herramientas alrededor (LLM, traducción, alertas, otras fuentes de datos), di qué aporta cada una.

El flujo previsto por el repositorio obtiene el pronóstico GFS mediante Open-Meteo (`app/gfs_forecast.py`), prepara las entradas meteorológicas y temporales junto con el relieve y aplica el ensamble Último Intento con los mismos componentes entrenados para Kaggle. El resultado son campos horarios de RH, T, U y V en la grilla de 3 km. Según la confirmación del equipo, el backend de Sysforce integra completamente el modelo final y publica sus resultados mediante una API.

WayraGo, desarrollado en Kotlin y Jetpack Compose, consume esta API para consultar pronósticos y alertas por localidad, descargar paquetes de datos y obtener mapas meteorológicos. Presenta temperatura en °C, humedad en porcentaje y viento mediante velocidad y dirección, junto con visualizaciones e historial. El cliente incluye almacenamiento local para conservar información descargada. El código del cliente y sus endpoints están en `app/android/`; el código del backend no está incluido en el ZIP revisado, por lo que su implementación y la ejecución integral del flujo no se han verificado independientemente. El script `app/ejemplo_producto.py` sigue siendo el ejemplo base y no constituye la integración final declarada por el equipo.

## 6. Limitaciones y próximos pasos

¿Dónde falla o es menos confiable tu modelo o tu producto (zonas, variables, horas)? ¿Que podrías agregarle al producto? ¿Qué harían con más tiempo?

El modelo se entrenó con un periodo limitado de 2024 y una región específica, por lo que su generalización a otras estaciones, años o regiones requiere evaluación adicional. Una grilla de 3 km no representa necesariamente el microclima de cada parcela; las heladas localizadas, los extremos meteorológicos y el viento en terrenos complejos merecen validación específica. No se dispone de resultados desagregados que permitan afirmar qué zonas, variables u horas presentan los mayores errores. El producto tampoco predice directamente precipitación ni humedad del suelo a partir de las cuatro variables del reto.

Con más tiempo, priorizaríamos validar las predicciones con observaciones de campo y agricultores, medir errores por altitud, localidad, variable y horizonte de pronóstico, evaluar la detección de heladas, medir latencia y consumo de recursos del backend, y ajustar las alertas a las necesidades de los cultivos. También fortaleceríamos la consulta sin conexión y la comunicación de la incertidumbre y antigüedad de los datos. Estas mejoras permitirían evaluar el impacto real del producto en las decisiones agrícolas.
