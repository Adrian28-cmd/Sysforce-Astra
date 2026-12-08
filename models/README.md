# Modelos de Sysforce-Astra

Último Intento y Valles y Exposición comparten el ensamble de modelos entrenados con los datos oficiales. El notebook de [train/](../train/submission_notebook.ipynb) reproduce ambos envíos y exporta los parámetros de las ramas entrenadas.

| Archivo | Contenido |
| --- | --- |
| `refinamiento_cnn.pt` | Pesos de la CNN de refinamiento espacial |
| `ciclo_diario.pt` | Pesos de la red del ciclo diario |
| `relieve_recurrente.pt` | Pesos de la red secuencial condicionada por el relieve |
| `lgb_relieve_balance_*.txt` | Árboles LightGBM por configuración y variable |
| `configuracion_ensamble.json` | Coeficientes de la corrección de Valles y configuración del ajuste de Último Intento |

Los archivos de PyTorch contienen el `state_dict`. El notebook vuelve a calcular las climatologías, las regresiones y las ramas de Kernel Ridge con los datos oficiales.
