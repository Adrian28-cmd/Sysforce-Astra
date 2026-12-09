# Reporte del producto · Sysforce-Astra / WayraGo

**Producto:** WayraGo, app Android conectada al backend Sysforce para consultar información meteorológica de localidades de la Cordillera Blanca.\
**Código:** este repositorio.\
**Integrantes:** Briceño Cabello, Cristhian Javier; Vilcas Pilco, Adrián; Villanueva Calderón, Jostin Daniel.  
**Video pitch:** https://youtu.be/MUhLsVp_X6Y?si=Qh3AzUd6AhtBx0bt

## 1. Modelo y arquitectura

El repositorio contiene un flujo reproducible para dos variantes de downscaling GFS→WRF: “Último Intento” y “Valles y Exposición”. El script/notebook usa entradas GFS y objetivos WRF de la competencia, variables `[RH, T, U, V]`, relieve y coordenadas. El ensamble incluye ramas neuronales PyTorch, modelos LightGBM y regresiones/climatologías recalculadas durante la reproducción. Los artefactos están en `models/`; el detalle de formas, pesos y reproducción está en [train/README.md](train/README.md) y [models/README.md](models/README.md).

El servidor está preparado para ejecutar inferencia con artefactos ya entrenados; el entrenamiento ocurre fuera del servidor. El pipeline de adquisición periódica de GFS y publicación de pronósticos reales todavía no está operativo en el despliegue documentado.

| Métrica/entregable | Estado documentado |
| --- | --- |
| Score de leaderboard público | No registrado en este repositorio; añadir captura/enlace de la submission oficial si se va a declarar. |
| Score de validación local | No registrado aquí como resultado verificable. |
| APK firmado para distribución | No incluido en GitHub. La guía permite generarlo desde `app/android`. |
| Tiempo de inferencia/hardware | No se consigna como benchmark de producto validado. |

## 2. Usuario y problema

WayraGo está orientada a personas que necesitan consultar condiciones del tiempo en localidades de la Cordillera Blanca. El repositorio no documenta entrevistas ni validación de usuario; los perfiles concretos (agricultura, guías, residentes, autoridades) deben confirmarse con el equipo y la investigación de campo.

## 3. Propuesta de valor

La app reúne en una interfaz Android localidades, resumen meteorológico, mapa, historial y avisos servidos por Sysforce. El valor esperado es acercar información de una grilla regional a consultas por localidad; su utilidad depende de que el servidor publique productos actuales y validados.

## 4. Diferenciación

El proyecto combina el flujo de downscaling de la competencia con un cliente móvil enfocado en la Cordillera Blanca. No se afirma superioridad de precisión frente a aplicaciones meteorológicas comerciales sin evaluación comparativa. La app diferencia procedencia/estado y no debe inventar datos cuando una localidad carece de publicaciones.

## 5. Uso de las salidas

El flujo previsto es: adquisición GFS → inferencia del modelo entrenado con grilla/relieve → publicación de productos versionados por Sysforce → consumo HTTPS por WayraGo. La app consulta catálogo, latest/package, historial, avisos y manifiesto de mapa. La ventana temporal de demo publica valores sintéticos marcados como **Datos de prueba** para comprobar la integración; no son pronósticos reales ni evaluación del modelo.

Estado real de despliegue: el endpoint/API y la inferencia del modelo están preparados, pero no está activa la ingesta programada GFS ni el ciclo de publicación continua de productos reales. En consecuencia, fuera de demo el backend puede no mostrar localidades/datos/avisos.

## 6. Limitaciones y siguientes pasos

1. Desplegar y monitorizar el productor GFS→inferencia→publicación con expiración de datos y alertas de fallo.
2. Validar las variantes con un corte temporal separado y la métrica oficial; registrar hardware, tiempo, semillas y score verificable.
3. Probar WayraGo con usuarios y dispositivos reales, y corregir interacción del mapa/accesibilidad según hallazgos.
4. Generar y distribuir un APK/AAB firmado con la clave controlada por el equipo; no publicar la clave.
5. Agregar nombres de integrantes, pitch y enlaces oficiales de la competencia antes de presentar el reporte.

## Instalación y documentación técnica

- [Instalación de Android](docs/INSTALAR_ANDROID.md)
- [Servidor Sysforce y API](docs/SERVIDOR_Y_API.md)
- [Arquitectura y formato de datos](docs/ARQUITECTURA_Y_DATOS.md)
- [README principal](README.md)
