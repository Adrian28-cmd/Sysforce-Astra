# Modelos de Sysforce-Astra

| Modelo | Pesos | Entrenamiento y generación del envío |
| --- | --- | --- |
| Campos | `refinamiento_cnn.pt`, `ciclo_diario.pt`, `relieve_recurrente.pt`, `lgb_relieve_balance_*.txt` y `refinamiento_campos.npz` | [train/submission_pucp.py](../train/submission_pucp.py) |
| Temperatura local | Pesos de Campos y `refinamiento_temperatura_local.npz` | [train/submission_temperatura.py](../train/submission_temperatura.py) |

Campos combina las tres redes, los árboles LightGBM y sus regresiones de interpolación inicial, detalle espacial y transiciones de tres horas. El modo `--preentrenado` carga los checkpoints y reconstruye las climatologías, los núcleos de regresión y las referencias históricas fuera de muestra con los datos oficiales.

Temperatura local entrena una regresión por celda y por hora UTC a partir del GFS, de la temperatura suavizada y de los gradientes espaciales de temperatura y vapor. Su checkpoint contiene las medias, escalas, interceptos y coeficientes. Durante la inferencia aplica una mezcla de 0.15 con la temperatura de Campos. Para aplicar el checkpoint usa el CSV de Campos como entrada.

[Comandos para reproducir ambos envíos](../train/README.md). Los checkpoints contienen parámetros aprendidos. Los datos oficiales se conservan en la copia local. Los dos envíos verificados están en [train/submissions/](../train/submissions/).
