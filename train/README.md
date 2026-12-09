<<<<<<< HEAD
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

## Predicción con una serie GFS nueva

```bash
python train/submission_pucp.py --gfs serie_gfs.npz --datos data --salida prediccion_wrf.csv
```

El argumento `--gfs` carga los pesos de `models/`. En `data/` se necesitan `train.npz` y `static.npz` oficiales para las etapas de calibración y la geometría. La serie nueva puede tener una cantidad variable de horas y se entrega en un archivo NPZ con estas dos claves.

| Clave | Formato |
=======
# Reproducción de los envíos de Sysforce-Astra

El notebook `submission_notebook.ipynb` reproduce las dos variantes del equipo a partir de los datos oficiales de la competencia.

| Variante | CSV que genera el notebook |
>>>>>>> 03cb3b099b973056eac4f9173920f2014c134dc7
| --- | --- |
| Último Intento | `submission.csv` |
| Valles y Exposición | `submission_pucp_valles_exposicion.csv` |

Este flujo sirve para reproducir/entrenar fuera del servidor y generar CSV de submission. No forma parte del proceso de instalación Android ni debe ejecutarse en el servidor Sysforce de producción. Coloca los archivos oficiales en `data/` o configura el acceso a la competencia en Kaggle para que el notebook los descargue.

Para reproducir el entrenamiento desde la raíz del repositorio, usa Python 3.12 y ejecuta:

```bash
pip install -r train/requirements.txt
python train/submission_pucp.py --datos data --salidas train/reproducido --pesos models
```

La ejecución reconstruye las ramas compartidas una vez y genera los dos CSV con los IDs y las columnas de la plantilla oficial. Conserva las semillas y la configuración de los modelos originales. Los checkpoints exportados se describen en [models/README.md](../models/README.md).

Las copias locales en `train/submissions/` conservan el contenido de los CSV originales. Git ignora los CSV y los archivos de datos. La reconstrucción de Valles y Exposición desde los datos oficiales puede diferir ligeramente de su CSV original porque el envío original utilizó un CSV intermedio de Ajuste Fino.
