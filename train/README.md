# Reproducción de los envíos de Sysforce-Astra

El notebook `submission_notebook.ipynb` reproduce las dos variantes del equipo a partir de los datos oficiales de la competencia.

| Variante | CSV que genera el notebook |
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
