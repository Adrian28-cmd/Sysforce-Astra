# Datos oficiales de la competencia

Coloca `train.npz`, `test.npz`, `static.npz` y `sample_submission.csv` juntos en esta carpeta o indica su ubicación con `--datos`. El entrenamiento prueba primero `/data`. Si usas la configuración predeterminada, también busca aquí y en la entrada de Kaggle antes de intentar una descarga.

- `train.npz` contiene 2 935 horas de GFS y sus campos WRF.
- `test.npz` contiene 792 horas de GFS para inferencia.
- `static.npz` contiene el relieve y las coordenadas de ambas grillas.
- `sample_submission.csv` establece los IDs, su orden y las columnas de salida.

Mantén los cuatro archivos en tu copia local. Las reglas del hackathon prohíben redistribuir los datos de la competencia. [Datos de Kaggle](https://www.kaggle.com/competitions/hackathon-ia-pucp-2026/data) · [Reglas](https://www.kaggle.com/competitions/hackathon-ia-pucp-2026/rules)
