# Entrenamiento y envíos a Kaggle

Desde la raíz del repositorio, instala las dependencias con Python 3.12.

```bash
python -m pip install -r requirements.txt
```

## Campos

```bash
python train/submission_pucp.py --datos data --salida submission_pucp_campos.csv
```

El entrenamiento guarda los pesos del ensamble en `models/`. Usa `--preentrenado` si quieres cargar los parámetros guardados. Cambia `CARPETA_DATOS` al inicio del script o indica otra carpeta con `--datos`. La ruta predeterminada es `/data` y el script también busca la carpeta `data/` del repositorio. [Notebook para Kaggle o Colab](submission_notebook.ipynb).

## Temperatura local

```bash
python train/submission_temperatura.py --datos data --base submission_pucp_campos.csv
```

El script carga `models/refinamiento_temperatura_local.npz` y genera `submission_pucp_temperatura_local.csv`. Añade `--entrenar` para volver a ajustar y exportar el checkpoint con los datos oficiales. También puedes pasar `--pesos` y `--salida` para utilizar otras rutas.

Si tienes el CSV de Campos que evaluó Kaggle, pásalo por `--base` para reproducir el envío de Temperatura local. Verificamos que tanto el reentrenamiento como la carga del checkpoint produjeron el mismo CSV byte por byte a partir de esa base. El resultado conserva las 646 800 filas y su orden. Al volver a ejecutar Campos en otro entorno, sus predicciones pueden variar por diferencias numéricas entre bibliotecas.

## CSV verificados

- [submission_pucp_campos.csv](submissions/submission_pucp_campos.csv)
- [submission_pucp_temperatura_local.csv](submissions/submission_pucp_temperatura_local.csv)

Cada archivo contiene 646 800 predicciones en el orden de la plantilla. GitHub permite descargar el CSV íntegro desde **Download raw file**. La vista de tabla de GitHub solo admite hasta 512 KB. [Documentación de GitHub](https://docs.github.com/en/repositories/working-with-files/using-files/working-with-non-code-files#rendering-csv-and-tsv-data).

Ejecuta el entrenamiento fuera del servidor de producción. Los archivos oficiales se descargan desde Kaggle y se conservan en `data/` de forma local.


## Predicción con una serie GFS nueva

```bash
python train/submission_pucp.py --gfs serie_gfs.npz --datos data --salida prediccion_wrf.csv
```

El argumento `--gfs` carga los pesos de `models/`. En `data/` se necesitan `train.npz` y `static.npz` oficiales para las etapas de calibración y la geometría. La serie nueva puede tener una cantidad variable de horas y se entrega en un archivo NPZ con estas dos claves.

| Clave | Formato |
| --- | --- |
| `X` | Matriz `(N, 17, 13, 4)` con humedad relativa (%), temperatura (K), viento hacia el este y hacia el norte (m/s), en ese orden. Usa la malla GFS definida en `static.npz`, con la primera fila al norte y la primera columna al oeste. |
| `times` | Una cadena UTC `YYYYMMDDHH` por mapa, en orden cronológico, con fechas posteriores al último dato de entrenamiento. |

Si ya tienes las matrices, puedes guardar el archivo con `np.savez_compressed("serie_gfs.npz", X=X, times=times)`. El proyecto también incluye `app.gfs_forecast.get_gfs_forecast` para descargar GFS reciente y generar el mismo archivo con `cache_path="serie_gfs.npz"`.

Incluye el día UTC completo cuando esté disponible. Las horas intermedias dan contexto al modelo. El CSV contiene una fila por celda de la malla WRF de 70 × 35 para cada hora disponible divisible por tres. La primera fila de esa malla está al sur. Usa las series externas para pronósticos del producto. Para reproducir el envío de la competencia, ejecuta el script con los archivos oficiales y omite `--gfs`.
