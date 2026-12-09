"""Entrena o aplica el refinamiento de temperatura sobre un envío de Campos."""

# Carpeta con train.npz, test.npz, static.npz y sample_submission.csv.
CARPETA_DATOS = "/data"

import argparse
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
import os
from pathlib import Path
import tempfile

import numpy as np
import pandas as pd
from scipy.ndimage import gaussian_filter
from threadpoolctl import threadpool_limits

RAIZ = Path(__file__).resolve().parents[1]
ARCHIVOS = ("train.npz", "test.npz", "static.npz", "sample_submission.csv")
COLUMNAS = ["RH", "T", "U", "V"]
REFERENCIAS = np.array([25.360, 2.0652, 2.6776, 2.0876], dtype=np.float32)
HORAS = tuple(range(3, 24, 3))
CELDAS = 70 * 35
MEZCLA = .15
VERSION = 1
NOMBRE_PESOS = "refinamiento_temperatura_local.npz"


@dataclass
class Datos:
    x: np.ndarray
    y: np.ndarray
    horas: np.ndarray
    tiempo: np.ndarray
    proyeccion: np.ndarray
    horas_test: np.ndarray


def carpeta_oficial(solicitada):
    candidatos = [solicitada]
    if solicitada == Path("/data"):
        candidatos += [RAIZ / "data",
                       Path("/kaggle/input/competitions/hackathon-ia-pucp-2026"),
                       Path("/kaggle/input/hackathon-ia-pucp-2026")]
    for carpeta in candidatos:
        if all((carpeta / nombre).is_file() for nombre in ARCHIVOS):
            return carpeta
    raise FileNotFoundError("Indica con --datos una carpeta que contenga " + ", ".join(ARCHIVOS))


def cargar_datos(carpeta):
    with np.load(carpeta / "train.npz", allow_pickle=False) as train:
        train_x = train["X"].astype(np.float32, copy=False)
        y = train["Y"].astype(np.float32, copy=False)
        train_stamps = train["times"].astype(str)
    with np.load(carpeta / "test.npz", allow_pickle=False) as test:
        test_x = test["X"].astype(np.float32, copy=False)
        test_stamps = test["times"].astype(str)
    if (train_x.shape, y.shape, test_x.shape) != (
        (2935, 17, 13, 4), (2935, 70, 35, 4), (792, 17, 13, 4),
    ) or (train_stamps.shape, test_stamps.shape) != ((2935,), (792,)):
        raise ValueError("Las formas no corresponden a los datos oficiales.")
    dates = pd.to_datetime(np.r_[train_stamps, test_stamps], format="%Y%m%d%H")
    if not dates.is_unique or not dates.is_monotonic_increasing:
        raise ValueError("Los timestamps UTC deben ser únicos y cronológicos.")
    with np.load(carpeta / "static.npz", allow_pickle=False) as static:
        if static["vars"].astype(str).tolist() != COLUMNAS:
            raise ValueError("El orden de variables de static.npz debe ser RH,T,U,V.")
        lat, lon = np.meshgrid(static["wrf_lats"], static["wrf_lons"], indexing="ij")
        glat, glon = static["gfs_lats"], static["gfs_lons"]
        ij = np.stack(((lat - glat[0]) / (glat[-1] - glat[0]) * (len(glat) - 1),
                       (lon - glon[0]) / (glon[-1] - glon[0]) * (len(glon) - 1)))
    y = y.reshape(-1, CELDAS, 4)
    return Datos(np.concatenate((train_x, test_x)), y, dates.hour.to_numpy(),
                 dates.to_numpy(dtype="datetime64[h]").astype(np.int64),
                 ij.reshape(2, -1).astype(np.float32), test_stamps)


def cargar_base(carpeta, datos, origen):
    muestra = pd.read_csv(carpeta / "sample_submission.csv", usecols=["id"], dtype={"id": str})
    base = pd.read_csv(origen, dtype={"id": str})
    if len(muestra) != 646800 or not muestra.id.is_unique or not muestra.id.equals(base.id):
        raise ValueError("Campos debe cubrir los 646 800 IDs de la plantilla en el mismo orden.")
    if list(base) != ["id", *COLUMNAS]:
        raise ValueError("Se esperan las columnas id,RH,T,U,V en el CSV de Campos.")
    stamps, iy, ix = muestra.id.str.split("_", expand=True).to_numpy().T
    indices = pd.Index(datos.horas_test).get_indexer(stamps)
    if (indices < 0).any():
        raise ValueError("La plantilla incluye horas fuera de test.npz.")
    solicitadas, inversa = np.unique(indices, return_inverse=True)
    fila, columna = iy.astype(int), ix.astype(int)
    if (len(solicitadas) != 264 or (np.bincount(inversa) != CELDAS).any()
            or ((fila < 0) | (fila >= 70) | (columna < 0) | (columna >= 35)).any()):
        raise ValueError("La plantilla debe contener las 264 mallas completas de 70 × 35.")
    valores = base[COLUMNAS].to_numpy(dtype=np.float32)
    if not np.isfinite(valores).all() or not base.RH.between(0, 100).all():
        raise ValueError("El CSV de Campos contiene valores inválidos.")
    puntos = inversa, fila, columna
    mapas = np.empty((len(solicitadas), 70, 35, 4), dtype=np.float32)
    mapas[puntos] = valores
    return base, len(datos.y) + solicitadas, mapas.reshape(-1, CELDAS, 4), puntos


def vecinos(tiempo, salto):
    solicitado = tiempo + salto
    indice = np.searchsorted(tiempo, solicitado).clip(0, len(tiempo) - 1)
    valido = (tiempo[indice] == solicitado) & (solicitado // 24 == tiempo // 24)
    return np.where(valido, indice, np.arange(len(tiempo)))


def atributos(datos, filas, mapas, hilos):
    campos = mapas.reshape(-1, 70, 35, 4).copy()
    campos[..., 1] -= 275
    vapor = np.log((campos[..., 0] / 100).clip(.015, 1.))
    vapor += 17.625 * (campos[..., 1] + 1.85) / (244.89 + campos[..., 1])
    with ThreadPoolExecutor(max_workers=min(hilos, 4)) as workers:
        campo_job = workers.submit(gaussian_filter, campos, (0, 1.35, 1.35, 0), mode="nearest")
        vapor_job = workers.submit(gaussian_filter, vapor, (0, 1.15, 1.15), mode="nearest")
        regional, vapor_suave = campo_job.result(), vapor_job.result()
    temperatura = regional[..., 1].copy()
    tiempo = datos.tiempo[filas]
    anterior, siguiente = (vecinos(tiempo, k) for k in (-3, 3))
    anterior = np.where(datos.horas[filas] == 3, np.arange(len(filas)), anterior)
    temperatura = .52 * temperatura + .24 * temperatura[anterior] + .24 * temperatura[siguiente]
    iy, ix = np.rint(datos.proyeccion).astype(int)
    gfs = (datos.x[filas][:, iy, ix] / REFERENCIAS).reshape(campos.shape)
    variables = np.concatenate((
        gfs, regional / REFERENCIAS, temperatura[..., None] / REFERENCIAS[1],
        vapor_suave[..., None], (vapor - vapor_suave)[..., None],
        np.gradient(temperatura, axis=1)[..., None], np.gradient(temperatura, axis=2)[..., None],
        np.gradient(vapor_suave, axis=1)[..., None], np.gradient(vapor_suave, axis=2)[..., None],
    ), axis=-1).reshape(len(filas), CELDAS, -1)
    suavizada = temperatura.reshape(len(filas), CELDAS)
    residuo = (campos[..., 1] - temperatura).reshape(len(filas), CELDAS)
    return variables, suavizada, residuo


def por_hora(hilos, tarea):
    trabajos = min(hilos, len(HORAS))
    with threadpool_limits(limits=max(1, hilos // trabajos), user_api="blas"):
        with ThreadPoolExecutor(max_workers=trabajos) as workers:
            return list(workers.map(tarea, HORAS))


def entrenar(datos, hilos):
    train = np.flatnonzero(datos.horas[:len(datos.y)] % 3 == 0)
    x, _, residuo = atributos(datos, train, datos.y[train], hilos)
    penalizacion = .25 * np.eye(x.shape[-1], dtype=np.float32)

    def ajustar(hora):
        indices = np.flatnonzero(datos.horas[train] == hora)
        w = np.exp2((datos.tiempo[train[indices]] - datos.tiempo[train[-1]]) / (24 * 48)).astype(np.float32)
        w /= w.sum()
        wb = w[None, :, None]
        centros, escalas, sesgos, coeficientes = [], [], [], []
        for j in range(0, CELDAS, 125):
            celdas = slice(j, j + 125)
            a = x[indices, celdas].transpose(1, 0, 2)
            y = residuo[indices, celdas].T[..., None]
            centro = (a * wb).sum(1, keepdims=True)
            sesgo = (y * wb).sum(1, keepdims=True)
            escala = np.sqrt(((a - centro)**2 * wb).sum(1, keepdims=True)).clip(.035)
            z = ((a - centro) / escala).clip(-4, 4)
            izquierda = z.transpose(0, 2, 1) * w
            beta = np.linalg.solve(izquierda @ z + penalizacion, izquierda @ (y - sesgo))
            centros.append(centro[:, 0])
            escalas.append(escala[:, 0])
            sesgos.append(sesgo[:, 0, 0])
            coeficientes.append(beta[..., 0])
        return tuple(np.concatenate(v) for v in (centros, escalas, sesgos, coeficientes))

    ajustes = por_hora(hilos, ajustar)
    return {nombre: np.stack(valores) for nombre, valores in
            zip(("centro", "escala", "sesgo", "coeficientes"), zip(*ajustes))}


def aplicar(datos, query, mapas, parametros, hilos):
    x, suavizada, _ = atributos(datos, query, mapas, hilos)
    pred = mapas[..., 1].copy()
    forma = (len(HORAS), CELDAS, x.shape[-1])
    for nombre in ("centro", "escala", "coeficientes", "sesgo"):
        esperada = forma[:2] if nombre == "sesgo" else forma
        if parametros[nombre].shape != esperada or not np.isfinite(parametros[nombre]).all():
            raise ValueError(f"El checkpoint de temperatura contiene parámetros inválidos en {nombre}.")
    if (parametros["escala"] <= 0).any():
        raise ValueError("Las escalas del checkpoint deben ser positivas.")

    def predecir(hora):
        i = HORAS.index(hora)
        indices = np.flatnonzero(datos.horas[query] == hora)
        for j in range(0, CELDAS, 125):
            sl = slice(j, j + 125)
            centro = parametros["centro"][i, sl, None, :]
            escala = parametros["escala"][i, sl, None, :]
            sesgo = parametros["sesgo"][i, sl, None, None]
            coef = parametros["coeficientes"][i, sl, :, None]
            consulta = ((x[indices, sl].transpose(1, 0, 2) - centro) / escala).clip(-4, 4)
            pred[indices, sl] = 275 + suavizada[indices, sl] + (sesgo + consulta @ coef)[..., 0].T

    por_hora(hilos, predecir)
    return mapas[..., 1] + MEZCLA * (pred - mapas[..., 1])


def escribir_atomico(destino, escribir):
    destino.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=destino.parent, prefix=destino.name + ".", delete=False) as tmp:
        temporal = Path(tmp.name)
    try:
        escribir(temporal)
        temporal.replace(destino)
    finally:
        temporal.unlink(missing_ok=True)


def guardar_pesos(destino, parametros):
    def escribir(temporal):
        with temporal.open("wb") as archivo:
            np.savez_compressed(archivo, version=VERSION, horas=HORAS, mezcla=MEZCLA, **parametros)
    escribir_atomico(destino, escribir)


def leer_pesos(path):
    with np.load(path, allow_pickle=False) as archive:
        if int(archive["version"]) != VERSION or tuple(archive["horas"]) != HORAS or float(archive["mezcla"]) != MEZCLA:
            raise ValueError("La versión del checkpoint no coincide con el modelo de temperatura.")
        return {k: archive[k] for k in ("centro", "escala", "sesgo", "coeficientes")}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--datos", type=Path, default=Path(CARPETA_DATOS))
    parser.add_argument("--base", type=Path, default=Path("submission_pucp_campos.csv"),
                        help="Ruta al CSV que genera train/submission_pucp.py.")
    parser.add_argument("--salida", type=Path, default=Path("submission_pucp_temperatura_local.csv"))
    parser.add_argument("--pesos", type=Path, default=RAIZ / "models" / NOMBRE_PESOS)
    parser.add_argument("--hilos", type=int, default=os.cpu_count() or 1)
    parser.add_argument("--entrenar", action="store_true", help="Ajusta y exporta los pesos antes de predecir.")
    args = parser.parse_args(argv)
    if args.hilos < 1:
        parser.error("--hilos debe ser positivo.")
    if (args.salida.suffix.lower() != ".csv" or args.salida.resolve() == args.base.resolve()
            or args.salida.name.lower() == "sample_submission.csv"):
        parser.error("--salida debe ser un CSV distinto del envío de Campos y de la plantilla.")
    if args.pesos.suffix.lower() != ".npz":
        parser.error("--pesos debe señalar un archivo NPZ.")
    if not args.base.is_file():
        parser.error("Falta el CSV de Campos. Genéralo con train/submission_pucp.py o indica --base.")
    if not args.entrenar and not args.pesos.is_file():
        parser.error("Falta el checkpoint de temperatura. Usa --entrenar para generarlo.")
    carpeta = carpeta_oficial(args.datos)
    if args.pesos.resolve() in {(carpeta / nombre).resolve() for nombre in ARCHIVOS}:
        parser.error("--pesos debe ser un archivo distinto de los datos oficiales.")
    datos = cargar_datos(carpeta)
    base, query, mapas, puntos = cargar_base(carpeta, datos, args.base)
    if args.entrenar:
        parametros = entrenar(datos, args.hilos)
        guardar_pesos(args.pesos, parametros)
        print(f"Pesos de temperatura guardados en {args.pesos.resolve()}", flush=True)
    else:
        parametros = leer_pesos(args.pesos)
    t = aplicar(datos, query, mapas, parametros, args.hilos).reshape(-1, 70, 35)[puntos]
    if not np.isfinite(t).all():
        raise ValueError("La predicción de temperatura contiene valores no finitos.")
    base["T"] = t
    escribir_atomico(args.salida, lambda path: base.to_csv(path, index=False, float_format="%.4f", lineterminator="\n"))
    print(f"CSV generado | {args.salida.resolve()} | {len(base):,} filas", flush=True)


if __name__ == "__main__":
    main()
