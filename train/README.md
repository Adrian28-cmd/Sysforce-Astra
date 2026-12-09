# Entrenamiento del ensamble Campos

Usa Python 3.12 y ejecuta desde la raíz del repositorio.

```bash
python -m pip install -r requirements.txt
python train/submission_pucp.py
```

El entrenamiento genera `submission.csv` con las 646 800 filas en el orden oficial y guarda los pesos en `models/`. Busca los datos primero en `/data` y luego en la carpeta `data/` del proyecto o en la entrada de Kaggle. Si no encuentra una copia con la ruta predeterminada, descarga los datos de la competencia.

Puedes cambiar `CARPETA_DATOS` al comienzo del script o indicar la ruta al ejecutarlo.

```bash
python train/submission_pucp.py --datos "/ruta/a/la/data" --salida train/submissions/submission.csv
```

Para reproducir el entrenamiento en Kaggle o Colab ejecuta [submission_notebook.ipynb](submission_notebook.ipynb). Si Kaggle solicita autenticación, acepta las reglas con tu cuenta y habilita `KAGGLE_API_TOKEN` como secreto de Colab.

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
