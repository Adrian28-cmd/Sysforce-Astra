# Pesos del ensamble Campos

| Archivos | Parámetros |
| --- | --- |
| `refinamiento_cnn.pt`, `ciclo_diario.pt`, `relieve_recurrente.pt` | Pesos de las tres redes compartidas por el ensamble |
| `lgb_relieve_balance_*.txt` | Árboles LightGBM por configuración y variable |
| `refinamiento_campos.npz` | Coeficientes, medias y escalas ajustados para la interpolación inicial, el detalle espacial y las transiciones de tres horas |

Carga estos pesos y genera el envío con los datos oficiales.

```bash
python train/submission_pucp.py --preentrenado --pesos models --salida submission.csv
```

El ensamble híbrido reconstruye sus climatologías, núcleos de regresión y calibraciones a partir de los archivos oficiales. En el modo `--preentrenado` todavía se recalculan las referencias históricas fuera de muestra, incluidas sus CNN de validación. El refinamiento Campos aplica sus parámetros guardados a las predicciones del ensamble base. Los archivos guardan parámetros aprendidos y excluyen el estado de los optimizadores.
