"""Reproduce Último Intento y Valles y Exposición para Sysforce-Astra."""

import argparse
import os
import sys
from pathlib import Path


OUTPUT_NAME = 'submission_pucp_ultimo_intento.csv'

REFERENCE_SOURCE = r'''
# %% Hackathon IA PUCP 2026 · Operador de ciclo diario GFS → WRF
# Ejecuta esta celda completa. Coloca los datos oficiales en /content/data o fija su carpeta.
# Deja VALIDAR_CORTES en False para entrenar y generar el CSV directamente.
import os
from pathlib import Path
import importlib.util
import subprocess
import sys

# Puedes subir el CSV de 0.50211 con su nombre original a /content/data.
CSV_BASE_050211 = os.environ.get("PUCP_BASE_050211") or None
CARPETA_DATOS = os.environ.get("PUCP_DATA_DIR") or None
CARPETA_SALIDA = os.environ.get("PUCP_OUT_DIR") or ("/content" if Path("/content").is_dir() else ".")
# Opcional: usa el CSV anterior (0.49704) para evitar volver a entrenar el ensamble de referencia.
CSV_BASE_049704 = os.environ.get("PUCP_BASE_CSV") or None
VALIDAR_CORTES = os.environ.get("PUCP_VALIDAR") == "1"
HILOS_CPU = max(1, min(4, os.cpu_count() or 1))

def preparar_dependencias():
    paquetes = [name for name in DEPENDENCIAS if importlib.util.find_spec(name) is None]
    if paquetes:
        subprocess.check_call([sys.executable, "-m", "pip", "install", "--quiet", *paquetes])

DEPENDENCIAS = ['scipy', 'threadpoolctl', 'lightgbm']
preparar_dependencias()

import math
from pathlib import Path
from dataclasses import dataclass
from time import perf_counter
from typing import NamedTuple

import numpy as np
import pandas as pd
import torch
from torch import nn
from torch.nn import functional as F

SLUG = "hackathon-ia-pucp-2026"
HALF_LIFE_DAYS = 30
NEURAL_EPOCHS = 7
V_L2 = 0.90
V_STRENGTH = 0.50
V_PEAK_UTC = 21
GAP_HOURS = 24
COLS = ["RH", "T", "U", "V"]
REF = torch.tensor([25.360, 2.0652, 2.6776, 2.0876])
SCALE = REF.reshape(1, 4, 1, 1)
device = torch.device("cpu")
FILES = ("train.npz", "test.npz", "static.npz", "sample_submission.csv")
CUTS = (
    ("Abril", "2024041000", "2024042400", .80),
    ("Mayo 1–15", "2024050100", "2024051600", .80),
    ("Mayo 16–31", "2024051600", "2024060100", .80),
    ("Junio 1–15", "2024060100", "2024061600", 1.60),
    ("Junio 16–30", "2024061600", "2024070100", 1.60),
)


def find_data(user_path):
    if user_path is not None:
        candidates = [user_path]
    else:
        candidates = [Path("data"), Path("."), Path("/content/data"),
                      Path(f"/kaggle/input/competitions/{SLUG}"), Path(f"/kaggle/input/{SLUG}")]
    for folder in candidates:
        if all((folder / file).is_file() for file in FILES):
            return folder
    if user_path is not None:
        missing = [name for name in FILES if not (user_path / name).is_file()]
        raise FileNotFoundError(f"Faltan en {user_path}: {', '.join(missing)}")
    if importlib.util.find_spec("kagglehub") is None:
        subprocess.check_call([sys.executable, "-m", "pip", "install", "--quiet", "kagglehub"])
    import kagglehub

    return Path(kagglehub.competition_download(SLUG))


def configure(data, threads):
    global wrf, train_t, test_t, gfs, topo, grid, dates, hours, date_hour, wrf_lat, wrf_lon
    global clock, lags, lag_weight, gfs_fine, step_lat, step_lon
    torch.set_num_threads(threads)
    torch.set_float32_matmul_precision("highest")
    with np.load(data / "train.npz", allow_pickle=False) as archive:
        train_x = archive["X"].astype(np.float32)
        train_t = archive["times"].astype(str)
        y = archive["Y"].astype(np.float32)
    with np.load(data / "test.npz", allow_pickle=False) as archive:
        test_x = archive["X"].astype(np.float32)
        test_t = archive["times"].astype(str)
    if (train_x.shape, y.shape, test_x.shape) != (
        (2935, 17, 13, 4), (2935, 70, 35, 4), (792, 17, 13, 4),
    ) or (train_t.shape, test_t.shape) != ((2935,), (792,)):
        raise ValueError("Las formas de train.npz y test.npz no coinciden con los datos oficiales.")
    with np.load(data / "static.npz", allow_pickle=False) as archive:
        glat, glon = archive["gfs_lats"], archive["gfs_lons"]
        topo = torch.from_numpy(archive["dem"].astype(np.float32))
        wrf_lat = torch.from_numpy(archive["wrf_lats"].astype(np.float32))
        wrf_lon = torch.from_numpy(archive["wrf_lons"].astype(np.float32))
        lat, lon = np.meshgrid(archive["wrf_lats"], archive["wrf_lons"], indexing="ij")
        if archive["vars"].astype(str).tolist() != COLS:
            raise ValueError("El orden de las variables de static.npz es inesperado.")
    wrf = torch.from_numpy(y.transpose(0, 3, 1, 2).copy())
    gfs = torch.from_numpy(np.concatenate((train_x, test_x)).transpose(0, 3, 1, 2).copy())
    grid = torch.from_numpy(np.stack((
        2 * (lon - glon[0]) / (glon[-1] - glon[0]) - 1,
        2 * (lat - glat[0]) / (glat[-1] - glat[0]) - 1,
    ), axis=-1).astype(np.float32)[None])
    if grid.shape != (1, 70, 35, 2) or grid.abs().max() > 1.001:
        raise ValueError("La malla WRF debe estar dentro del dominio GFS.")
    if not all(torch.isfinite(x).all() for x in (wrf, gfs, topo, grid)):
        raise ValueError("Las matrices de entrada contienen valores no finitos.")
    dates = pd.to_datetime(np.concatenate((train_t, test_t)), format="%Y%m%d%H")
    if not dates.is_unique or not dates.is_monotonic_increasing:
        raise ValueError("Las horas oficiales deben ser únicas y estar ordenadas.")
    hours = torch.from_numpy(dates.hour.to_numpy(dtype=np.int64, copy=True))
    date_hour = torch.from_numpy(dates.to_numpy(dtype="datetime64[h]").astype(np.int64))
    angle = hours.float() * (2 * math.pi / 24)
    clock = torch.stack((angle.sin(), angle.cos()), dim=1)
    lag_ids = np.column_stack([dates.get_indexer(dates - pd.Timedelta(hours=k)) for k in range(3)])
    lags = torch.from_numpy(np.where(lag_ids >= 0, lag_ids, np.arange(len(dates))[:, None]))
    lag_weight = torch.tensor([0.55, 0.25, 0.20]).sqrt().view(1, 3, 1)
    # Desplazamiento normalizado de tres horas para viento en metros por segundo.
    step_lat = 2 * 3 * 3600 / (abs(glat[-1] - glat[0]) * 111200)
    step_lon = 2 * 3 * 3600 / (abs(glon[-1] - glon[0]) * 111200 * math.cos(math.radians(float(lat.mean()))))
    gfs_fine = project(gfs)


# Funciones del ensamble de referencia.
def hourly_mean(fields, rows, weight):
    membership = F.one_hot(hours[rows], num_classes=24).T.float()
    membership = membership * weight[None, :]
    counts = membership.sum(1, keepdim=True)
    if (counts == 0).any():
        raise ValueError("El tramo de ajuste debe incluir las 24 horas UTC.")
    return ((membership @ fields[rows].flatten(1)) / counts).reshape(24, *fields.shape[1:])


def project(fields, positions=None):
    if positions is None:
        positions = grid
    return F.grid_sample(
        fields, positions.expand(len(fields), -1, -1, -1),
        padding_mode="border", align_corners=True,
    )


def features(gfs_mean, std):
    anomaly = (gfs - gfs_mean[hours]) / std
    local = project(anomaly, grid[:, ::8, ::4]).flatten(1)
    regional = F.adaptive_avg_pool2d(anomaly, (8, 6)).flatten(1)
    local = (local[lags] * lag_weight).flatten(1) * math.sqrt(0.60 / local.shape[1])
    regional = (regional[lags] * lag_weight).flatten(1) * math.sqrt(0.35 / regional.shape[1])
    return torch.cat((local, regional, clock * math.sqrt(0.05)), dim=1)


def kernel(left, right, bandwidth=None):
    similarity = left @ right.T
    distance = (left.square().sum(1, keepdim=True)
                + right.square().sum(1)[None, :] - 2 * similarity).clamp_min_(0)
    if bandwidth is None:
        bandwidth = distance.median().clamp_min(1e-4)
    k = (0.50 * torch.exp(-distance / (0.5 * bandwidth))
         + 0.30 * torch.exp(-distance / (2 * bandwidth))
         + 0.20 * similarity)
    return k, bandwidth


def period_weight(rows):
    t = date_hour[rows]
    days = (t.max() - t).float() / 24
    w = torch.exp2(-days / HALF_LIFE_DAYS)
    w = w * torch.where(hours[rows] % 3 == 0, 1.0, 0.20)
    return w / w.mean()


def calibrate(train, query):
    weight = period_weight(train)
    gfs_mean = hourly_mean(gfs, train, weight)
    wrf_mean = hourly_mean(wrf, train, weight)

    gfs_train = gfs[train]
    w = weight[:, None, None, None]
    mean = (gfs_train * w).mean((0, 2, 3), keepdim=True)
    std = (
        ((gfs_train - mean).square() * w)
        .mean((0, 2, 3), keepdim=True)
        .sqrt()
        .clamp_min(1e-6)
    )

    # Conserva la calibración ponderada del modelo de 30 días.
    mean_fine = project(gfs_mean)
    a = (gfs_fine[train] - mean_fine[hours[train]]) / std
    b = (wrf[train] - wrf_mean[hours[train]]) / SCALE
    n = len(train)

    gram = torch.einsum("nchw,ndhw->hwcd", a * w, a) / n
    rhs = torch.einsum("nchw,ndhw->hwcd", a * w, b) / n
    beta = torch.linalg.solve(gram + 0.05 * torch.eye(4, device=device), rhs)
    residuals = (b - torch.einsum("nchw,hwcd->ndhw", a, beta)).flatten(1)

    a_query = (gfs_fine[query] - mean_fine[hours[query]]) / std
    prediction = (
        wrf_mean[hours[query]]
        + torch.einsum("nchw,hwcd->ndhw", a_query, beta) * SCALE
    )

    return weight, gfs_mean, std, residuals, prediction


def solve(cross, k, weight, alpha):
    system = (k + k.T) * 0.5
    system.diagonal().add_(alpha / weight)
    factor = torch.linalg.cholesky(system)
    return torch.cholesky_solve(cross.T.contiguous(), factor).T


@torch.no_grad()
def polynomial(train, query):
    u=torch.ones(len(train))
    xm=hourly_mean(gfs,train,u)
    ym=hourly_mean(wrf,train,u)
    scale=gfs[train].std((0,2,3),unbiased=False).clamp_min(1e-6).view(1,4,1,1)
    z=(gfs-xm[hours])/scale
    pad=F.pad(z,(1,1,1,1),mode="replicate")
    dx=.5*(pad[:,:,1:-1,2:]-pad[:,:,1:-1,:-2])
    dy=.5*(pad[:,:,2:,1:-1]-pad[:,:,:-2,1:-1])
    regional=F.avg_pool2d(z,5,stride=1,padding=2,count_include_pad=False)
    full=torch.cat((z,z-z[lags[:,2]],dx,dy,regional),dim=1)
    dst=grid.reshape(1,2450,1,2)
    rhs=((wrf[train]-ym[hours[train]])/SCALE).flatten(2)
    results=[]
    for start in range(0,2450,96):
        stop=min(start+96,2450)
        q=project(full,dst[:,start:stop]).squeeze(-1).permute(2,0,1)
        current=q[:,:,:4].clamp(-5,5)
        q=torch.cat((q,current.square(),current[:,:,2:3]*current[:,:,3:4],
                     current*clock[None,:,:1],current*clock[None,:,1:]),dim=-1)
        a=q[:,train]
        mean=a.mean(1,keepdim=True)
        std=a.std(1,keepdim=True,unbiased=False).clamp_min(.10)
        a=(a-mean)/std
        b=rhs[:,:,start:stop].permute(2,0,1)
        at=a.transpose(1,2)
        coef=torch.linalg.solve(at@a/len(train)+.12*torch.eye(a.shape[-1]),at@b/len(train))
        results.append(((q[:,query]-mean)/std)@coef)
    return ym[hours[query]]+torch.cat(results).permute(1,2,0).reshape(-1,4,70,35)*SCALE

@torch.no_grad()
def predict_hybrid(train, query, alpha, normalize_by_hour=False):
    weight, gfs_mean, std, residuals, prediction = calibrate(train, query)
    # Combina información del dominio completo y del vecindario de cada sector.
    # Mezcla las bases y calcula el error restante solo en las horas de ajuste.
    local_maps = polynomial(train, torch.cat((train, query)))
    local_train = local_maps[:len(train)]
    local_query = local_maps[len(train):]
    local_residuals = ((wrf[train] - local_train) / SCALE).flatten(1)
    residuals = 0.5 * residuals + 0.5 * local_residuals
    prediction = 0.5 * prediction + 0.5 * local_query

    # Separa el patrón regional del detalle en la malla fina.
    maps = residuals.reshape(-1, 4, 70, 35)
    coarse = F.avg_pool2d(
        F.pad(maps, (5, 5, 5, 5), mode="replicate"), 11, stride=1
    ).flatten(1)
    fine = residuals - coarse

    descriptor_std = std
    if normalize_by_hour:
        # Calcula la variabilidad de las anomalías por celda y hora.
        # La calibración GFS–WRF sigue usando su escala original.
        centered = gfs[train] - gfs_mean[hours[train]]
        squared = centered.square()
        membership = F.one_hot(hours[train], 24).T.float() * weight[None, :]
        by_hour = (membership @ squared.flatten(1)) / membership.sum(1, keepdim=True)
        by_hour = by_hour.reshape(24, 4, 17, 13)
        by_cell = (squared * weight[:, None, None, None]).mean(0, keepdim=True)
        descriptor_std = (0.60 * by_hour[hours] + 0.40 * by_cell).sqrt().clamp_min(0.05)

    global_features = features(gfs_mean, descriptor_std)
    variable_weight = torch.tensor(
        [0.55, 0.55, 1.45, 1.45], device=device
    ).sqrt().view(1, 4, 1, 1)
    wind_features = ((gfs - gfs_mean[hours]) / descriptor_std) * variable_weight

    dy, dx = torch.meshgrid(
        torch.linspace(-2 / 16, 2 / 16, 5, device=device),
        torch.linspace(-2 / 12, 2 / 12, 5, device=device),
        indexing="ij",
    )
    offsets = torch.stack((dx, dy), dim=-1)[None]
    vertical = ((torch.linspace(0, 1, 70, device=device) - 0.22) / 0.56).clamp(0, 1)
    horizontal = ((torch.linspace(0, 1, 35, device=device) - 0.22) / 0.56).clamp(0, 1)

    for i, center_row in enumerate((17, 52)):
        for j, center_col in enumerate((8, 26)):
            positions = (grid[0, center_row, center_col] + offsets).clamp(-1, 1)
            patch = project(wind_features, positions).flatten(1)
            local = (patch[lags] * lag_weight).flatten(1) / math.sqrt(patch.shape[1])
            descriptors = torch.cat(
                (global_features * math.sqrt(0.55), local * math.sqrt(0.45)),
                dim=1,
            )

            k, width = kernel(descriptors[train], descriptors[train])
            cross, _ = kernel(descriptors[query], descriptors[train], width)
            regional_coeff = solve(cross, k, weight, 0.60 * alpha)
            local_coeff = solve(cross, k, weight, 2.00 * alpha)
            correction = (regional_coeff @ coarse + local_coeff @ fine).reshape_as(prediction)

            # Mezcla los sectores en las zonas de transición.
            wy = vertical if i else 1 - vertical
            wx = horizontal if j else 1 - horizontal
            blend = (wy[:, None] * wx[None, :])[None, None]
            prediction += blend * correction * SCALE

    return prediction


@torch.no_grad()
def coarse_stage(train, query, alpha):
    """Predice WRF a 15 km y genera entradas fuera de bloque para el refinamiento."""
    w = period_weight(train)
    xm = hourly_mean(gfs, train, w)
    sd = gfs[train].std((0, 2, 3), unbiased=False).clamp_min(1e-6).view(1, 4, 1, 1)
    z = features(xm, sd)
    k, width = kernel(z[train], z[train])
    cross, _ = kernel(z[query], z[train], width)
    k = 0.5 * (k + k.T) + 1.0
    k.diagonal().add_(alpha / w)
    chol = torch.linalg.cholesky(k)
    gfs_pool = F.avg_pool2d(gfs_fine, 5)
    delta = (F.avg_pool2d(wrf[train], 5) - gfs_pool[train]) / SCALE
    target = delta.flatten(1)
    coefs = torch.cholesky_solve(target, chol)
    query_coarse = gfs_pool[query] + ((cross + 1.0) @ coefs).reshape(-1, 4, 14, 7) * SCALE

    # La identidad matricial reproduce el reajuste sin cada bloque semanal
    # y sin las 24 horas adyacentes. Así se prepara la entrada de la segunda etapa.
    inverse = torch.cholesky_inverse(chol)
    clock_train = date_hour[train]
    week = (clock_train - clock_train.min()) // 168
    crossfit = torch.empty_like(target)
    for block in week.unique():
        idx = torch.nonzero(week == block, as_tuple=True)[0]
        begin = clock_train[idx].min() - 24
        end = clock_train[idx].max() + 24
        expanded = torch.nonzero((clock_train >= begin) & (clock_train <= end), as_tuple=True)[0]
        correction = torch.linalg.solve(inverse[expanded][:, expanded], coefs[expanded])
        crossfit[idx] = target[idx] - correction[torch.searchsorted(expanded, idx)]
    fit_coarse = gfs_pool[train] + crossfit.reshape(-1, 4, 14, 7) * SCALE
    return fit_coarse, query_coarse, xm, sd



def terrain_wind_features(wind, east, north, phase):
    """Interacciones del flujo con la pendiente y el ciclo diario."""
    # Recupera U y V en m/s antes de proyectar su dirección.
    u = wind[:, :, 0] * REF[2]
    v = wind[:, :, 1] * REF[3]
    along = u * east + v * north
    across = -u * north + v * east
    uphill = along.clamp_min(0)
    downhill = (-along).clamp_min(0)
    flow = torch.stack((uphill, downhill, across), dim=-1)
    return torch.cat((
        flow * phase[None, :, :1],
        flow * phase[None, :, 1:],
        (uphill * across.abs())[:, :, None],
        (downhill * across.abs())[:, :, None],
    ), dim=-1)


def v_increment(extra, train_design, query_design, response, gram, coefficients, weight):
    """Calcula la corrección conjunta de V con mayor penalización para las entradas nuevas."""
    n = train_design.shape[1]
    w = weight[None, :, None]
    square_root = w.sqrt()
    train_extra = extra[:, :n]
    mean = (train_extra * w).mean(dim=1, keepdim=True)
    std = ((train_extra - mean).square() * w).mean(dim=1, keepdim=True)
    std = std.sqrt().clamp_min(0.12)
    fit_extra = (train_extra - mean) / std * square_root
    test_extra = (extra[:, n:] - mean) / std

    # Resuelve el sistema aumentado sin recalcular RH, T ni U.
    cross = train_design.transpose(1, 2) @ fit_extra / n
    transfer = torch.linalg.solve(gram, cross)
    covariance = fit_extra.transpose(1, 2) @ fit_extra / n
    regularized = covariance - cross.transpose(1, 2) @ transfer
    regularized = 0.5 * (regularized + regularized.transpose(1, 2))
    regularized = regularized + V_L2 * torch.eye(regularized.shape[-1])
    rhs = fit_extra.transpose(1, 2) @ (response * square_root) / n
    rhs = rhs - cross.transpose(1, 2) @ coefficients
    learned = torch.linalg.solve(regularized, rhs)
    return ((test_extra - query_design @ transfer) @ learned).squeeze(-1)


def v_gate(query):
    """Concentra el ajuste en las 16:00 de Lima y lo atenúa a ambos lados."""
    distance = ((hours[query] - V_PEAK_UTC + 12) % 24 - 12).abs().float()
    return (1 - distance / 3).clamp(0, 1)


@torch.no_grad()
def two_stage(train, query, coarse_result):
    """Reconstruye el mapa fino mediante una ridge condicionada al flujo y al relieve."""
    coarse_fit, coarse_query, xm, std = coarse_result
    w=period_weight(train)
    wrf_mean=hourly_mean(wrf,train,w)
    combined=torch.cat((train,query))
    n=len(train)

    def upscale(maps):
        return F.interpolate(maps,size=(70,35),mode="bilinear",align_corners=False)

    climate_detail=wrf_mean-upscale(F.avg_pool2d(wrf_mean,5))
    coarse_maps=upscale(torch.cat((coarse_fit,coarse_query)))
    baseline=coarse_maps+climate_detail[hours[combined]]
    residual=((wrf[train]-baseline[:n])/SCALE).flatten(2)

    z=(gfs-xm[hours])/std
    zz=z[combined]
    pad=F.pad(zz,(1,1,1,1),mode="replicate")
    dx=.5*(pad[:,:,1:-1,2:]-pad[:,:,1:-1,:-2])
    dy=.5*(pad[:,:,2:,1:-1]-pad[:,:,:-2,1:-1])
    features_gfs=torch.cat((zz,zz-z[lags[combined,2]],dx,dy),dim=1)
    broad=((baseline-wrf_mean[hours[combined]])/SCALE).flatten(2)
    coarse_norm=(coarse_maps/SCALE).flatten(2)
    topo_pad=F.pad(topo[None,None],(1,1,1,1),mode="replicate")[0,0]
    tx=(topo_pad[1:-1,2:]-topo_pad[1:-1,:-2]).flatten()
    ty=(topo_pad[2:,1:-1]-topo_pad[:-2,1:-1]).flatten()
    mag=torch.sqrt(tx.square()+ty.square()).clamp_min(1e-6)
    tx = tx / mag
    ty = ty / mag
    positions=grid.reshape(1,2450,1,2)
    weights=w.sqrt()[None,:,None]
    hour_phase=clock[combined]
    output = []
    wind_adjustments = []
    for start in range(0,2450,96):
        stop=min(start+96,2450)
        g=project(features_gfs,positions[:,start:stop]).squeeze(-1).permute(2,0,1)
        b=broad[:,:,start:stop].permute(2,0,1)
        actual=coarse_norm[:,:,start:stop].permute(2,0,1)
        wind=actual[:,:,2:4]
        flow=wind[:,:,0]*tx[start:stop,None]+wind[:,:,1]*ty[start:stop,None]
        d=torch.cat((g,b,b.square().clamp_max(25),b*hour_phase[None,:,:1],
                     b*hour_phase[None,:,1:],flow.clamp_min(0)[:,:,None],
                     flow.clamp_max(0)[:,:,None]),dim=-1)
        fit_features=d[:,:n]
        mu=(fit_features*w[None,:,None]).mean(1,keepdim=True)
        sd=((fit_features-mu).square()*w[None,:,None]).mean(1,keepdim=True).sqrt().clamp_min(.08)
        m=(fit_features-mu)/sd*weights
        r=residual[:,:,start:stop].permute(2,0,1)
        rmean=(r*w[None,:,None]).mean(1,keepdim=True)
        rhs=m.transpose(1,2)@((r-rmean)*weights)/n
        gram=m.transpose(1,2)@m/n+.16*torch.eye(m.shape[-1])
        coef=torch.linalg.solve(gram,rhs)
        query_design = (d[:, n:] - mu) / sd
        output.append(query_design @ coef + rmean)
        extra = terrain_wind_features(
            wind, tx[start:stop, None], ty[start:stop, None], hour_phase
        )
        wind_adjustments.append(v_increment(
            extra, m, query_design, (r - rmean)[:, :, 3:4],
            gram, coef[:, :, 3:4], w,
        ))

    fine = torch.cat(output).permute(1, 2, 0).reshape(-1, 4, 70, 35)
    correction_v = torch.cat(wind_adjustments).T.reshape(-1, 70, 35) * REF[3]
    correction_v = correction_v * (V_STRENGTH * v_gate(query))[:, None, None]
    return baseline[n:] + fine * SCALE, correction_v


class RefineBlock(nn.Module):
    def __init__(self, width, dilation):
        super().__init__()
        self.layer=nn.Sequential(
            nn.Conv2d(width,width,3,padding=dilation,dilation=dilation,bias=False),
            nn.GroupNorm(4,width),nn.SiLU(),
            nn.Conv2d(width,width,1,bias=False),nn.GroupNorm(4,width),
        )

    def forward(self, z):
        return F.silu(z + self.layer(z))


def fine_neural(train, query, coarse_result):
    """Aprende una corrección convolucional a partir del mapa grueso y del DEM."""
    c0, c1, xm, sd = coarse_result
    weight=period_weight(train)
    ym=hourly_mean(wrf,train,weight)
    n=len(train)
    combined=torch.cat((train,query))

    def up(maps):
        return F.interpolate(maps, size=(70, 35), mode="bilinear", align_corners=False)

    coarse=up(torch.cat((c0,c1)))
    detail=ym-up(F.avg_pool2d(ym,5))
    baseline=coarse+detail[hours[combined]]
    gfn=project(((gfs-xm[hours])/sd)[lags[combined]].flatten(1,2))
    anomaly=(baseline-ym[hours[combined]])/SCALE
    phase=clock[combined,:,None,None].expand(-1,-1,70,35)
    pad=F.pad(topo[None,None],(1,1,1,1),mode="replicate")[0,0]
    dx=pad[1:-1,2:]-pad[1:-1,:-2]
    dy=pad[2:,1:-1]-pad[:-2,1:-1]
    sc=(dx.square()+dy.square()).sqrt().clamp_min(1)
    coords=grid[0].permute(2,0,1)
    terrain=torch.cat((torch.stack(((topo-topo.mean())/topo.std(), dx/sc, dy/sc,
                                    torch.log1p(sc)/6)),coords),dim=0)
    inputs=torch.cat((gfn,anomaly,detail[hours[combined]]/SCALE,phase,
                      terrain[None].expand(len(combined),-1,-1,-1)),1)
    target=(wrf[train]-baseline[:n])/SCALE
    torch.manual_seed(17)
    rng=np.random.default_rng(17)
    width=20
    net=nn.Sequential(nn.Conv2d(inputs.shape[1],width,1),
                      RefineBlock(width,1),RefineBlock(width,2),RefineBlock(width,4),
                      nn.Conv2d(width,4,1))
    nn.init.zeros_(net[-1].weight)
    nn.init.zeros_(net[-1].bias)
    optimizer=torch.optim.AdamW(net.parameters(),lr=.002,weight_decay=.001)
    epochs = NEURAL_EPOCHS
    scheduler=torch.optim.lr_scheduler.CosineAnnealingLR(optimizer,T_max=epochs,eta_min=.0003)
    for epoch in range(epochs):
        net.train()
        order=rng.permutation(n)
        for start in range(0,n,32):
            idx=torch.from_numpy(order[start:start+32])
            optimizer.zero_grad(set_to_none=True)
            pred=net(inputs[idx])
            sq=(pred-target[idx]).square().mean((1,2,3))
            loss=(sq*weight[idx]).sum()/weight[idx].sum()
            loss.backward()
            optimizer.step()
        scheduler.step()
        if (epoch + 1) % 3 == 0 or epoch + 1 == epochs:
            print(f"Refinamiento de la malla: época {epoch + 1}/{epochs}", flush=True)
    net.eval()
    if len(train) == len(wrf):
        save_neural("refinamiento_cnn", net)
    with torch.no_grad():
        corr=torch.cat([net(batch) for batch in inputs[n:].split(32)])
    return baseline[n:]+corr*SCALE


def predict_final(train, query, alpha):
    """Combina tres predicciones ajustadas con el mismo tramo oficial."""
    coarse_result = coarse_stage(train, query, 0.80)
    hybrid = predict_hybrid(train, query, alpha)
    normalized = predict_hybrid(train, query, alpha, normalize_by_hour=True)
    linear, correction_v = two_stage(train, query, coarse_result)
    nonlinear = fine_neural(train, query, coarse_result)
    for prediction in (hybrid, normalized, linear, nonlinear):
        prediction[:, 0].clamp_(0, 100)
    baseline = 0.60 * hybrid + 0.25 * linear + 0.15 * nonlinear
    experiment = baseline.clone()
    experiment[:, 3] += 0.25 * correction_v
    # Sustituye la mitad de la contribución del híbrido (0.60 / 2).
    improved = experiment + 0.30 * (normalized - hybrid)
    improved[:, 0].clamp_(0, 100)
    return experiment, improved


def score(pred, rows):
    pred = torch.cat((pred[:, :1].clamp(0, 100), pred[:, 1:]), dim=1)
    rmse = (pred - wrf[rows]).square().mean((0, 2, 3)).sqrt()
    return (1 - (rmse / REF).mean()).item(), rmse.tolist()


# Variantes nuevas para el ensamble de downscaling. Solo consumen datos oficiales.
class Config(NamedTuple):
    mode: str
    alpha: float = 1.0
    mix: float = 0.30
    days: float = 30.0
    phase: float = 0.0
    detail: float = 1.0
    phase_width: float = 1.5
    phase_linear: bool = False


CONFIGS = {
    "fase95_estrecha": Config("normal", .60, phase=.95, phase_width=3.5),
    "fase_aguas_arriba": Config("upwind", .70, .35, 40, .95, phase_width=2.5, phase_linear=True),
}


def lag_at(offset):
    """Busca la hora UTC exacta y devuelve también una máscara de disponibilidad."""
    index = dates.get_indexer(dates - pd.Timedelta(hours=offset))
    present = index >= 0
    return torch.from_numpy(np.where(present, index, np.arange(len(dates)))), torch.from_numpy(present)


def upstream_patch(anomaly, positions, lag3, available, latitude_step, longitude_step, terrain):
    """Muestrea en t-3 el GFS aguas arriba según el viento oficial en t."""
    wind = project(gfs[:, 2:4], positions).permute(0, 2, 3, 1)
    # El rango normalizado del GFS crece al este y al sur, respectivamente.
    offset = wind * torch.tensor((-longitude_step, latitude_step))
    moved = (positions + offset.clamp(-0.28, 0.28)).clamp(-1, 1)
    x = F.grid_sample(anomaly[lag3], moved, align_corners=True, padding_mode="border")
    # El relieve aporta la dirección predominante de cada mitad de la grilla.
    normal_wind = wind @ terrain
    aligned = torch.stack((normal_wind.clamp_min(0), (-normal_wind).clamp_min(0)), dim=1)
    aligned = aligned.flatten(1) / math.sqrt(2 * np.prod(positions.shape[1:3]))
    x = x * available[:, None, None, None]
    return torch.cat((x.flatten(1) / math.sqrt(x[0].numel()), 0.17 * aligned), dim=1)


def sector_terrain(i, j):
    sector = topo[i * 35:(i + 1) * 35, j * 17:(j + 1) * 17]
    north, east = torch.gradient(sector / 1000, dim=(0, 1))
    slopes = torch.stack((east.flatten(), north.flatten()), dim=1)
    _, direction = torch.linalg.eigh(slopes.T @ slopes)
    return direction[:, -1]


def stack_blocks(*blocks):
    return torch.cat([values * math.sqrt(weight) for values, weight in blocks if weight > 0], dim=1)


def similarity_terms(fit, query, descriptor):
    x = descriptor[fit]
    y = descriptor[query]
    fit_dot = x @ x.T
    cross_dot = y @ x.T
    norm = x.square().sum(1)
    dist = (norm[:, None] + norm[None] - 2 * fit_dot).clamp_min_(0)
    cross_dist = (y.square().sum(1, keepdim=True) + norm[None] - 2 * cross_dot).clamp_min_(0)
    # La mediana solo usa pares del tramo de ajuste.
    bandwidth = dist[::4, ::4].median().clamp_min(1e-4)
    def rbf(d):
        return 0.50 * torch.exp(-d / (0.5 * bandwidth)) + 0.30 * torch.exp(-d / (2 * bandwidth))
    return rbf(dist), rbf(cross_dist), fit_dot, cross_dot


@torch.no_grad()
def candidate_maps(fit, query, alpha, names):
    """Ajusta una rama híbrida por configuración y comparte sus cálculos espaciales."""
    if not names:
        return {}
    settings = {name: CONFIGS[name] for name in names}
    baseline_weight, mean, _, residual, linear_base = calibrate(fit, query)
    local_base = polynomial(fit, torch.cat((fit, query)))
    residual = 0.5 * residual + 0.5 * ((wrf[fit] - local_base[:len(fit)]) / SCALE).flatten(1)
    linear_base = 0.5 * (linear_base + local_base[len(fit):])
    maps = residual.reshape(-1, 4, 70, 35)
    regional = F.avg_pool2d(F.pad(maps, (5, 5, 5, 5), mode="replicate"), 11, stride=1)
    detail = maps - regional
    squared = (gfs[fit] - mean[hours[fit]]).square()
    membership = F.one_hot(hours[fit], 24).T.float() * baseline_weight
    var_hour = ((membership @ squared.flatten(1)) / membership.sum(1, keepdim=True)).reshape(24, 4, 17, 13)
    var_cell = (squared * baseline_weight[:, None, None, None]).mean(0)
    std = (0.60 * var_hour[hours] + 0.40 * var_cell).sqrt().clamp_min(0.05)
    z = (gfs - mean[hours]) / std
    global_features = features(mean, std)
    wind_feature = z * torch.tensor([0.55, 0.55, 1.45, 1.45]).sqrt()[None, :, None, None]

    lag3, avail3 = lag_at(3)

    cosine_fit = clock[fit] @ clock[fit].T
    cosine_cross = clock[query] @ clock[fit].T
    phase_kernels = {
        width: (torch.exp(width * (cosine_fit - 1)), torch.exp(width * (cosine_cross - 1)))
        for width in {cfg.phase_width for cfg in settings.values() if cfg.phase > 0}
    }
    dy, dx = torch.meshgrid(torch.linspace(-2 / 16, 2 / 16, 5),
                            torch.linspace(-2 / 12, 2 / 12, 5), indexing="ij")
    offsets = torch.stack((dx, dy), dim=-1)[None]
    vertical = ((torch.linspace(0, 1, 70) - 0.22) / 0.56).clamp(0, 1)
    horizontal = ((torch.linspace(0, 1, 35) - 0.22) / 0.56).clamp(0, 1)
    results = {name: linear_base.clone() for name in names}
    ages = (date_hour[fit].max() - date_hour[fit]).float() / 24
    trained_hour = torch.where(hours[fit] % 3 == 0, 1.0, 0.20)
    extra_names = {cfg.mode for cfg in settings.values()}

    for iy, center_row in enumerate((17, 52)):
        for ix, center_col in enumerate((8, 26)):
            positions = (grid[0, center_row, center_col] + offsets).clamp(-1, 1)
            patch = project(wind_feature, positions).flatten(1)
            local = (patch[lags] * lag_weight).flatten(1) / math.sqrt(patch.shape[1])
            common = stack_blocks((global_features, 0.55), (local, 0.45))
            upwind = upstream_patch(z, positions, lag3, avail3, step_lat, step_lon, sector_terrain(iy, ix))
            wy = vertical if iy else 1 - vertical
            wx = horizontal if ix else 1 - horizontal
            ys = torch.where(wy > 0)[0]
            xs = torch.where(wx > 0)[0]
            rs, cs = slice(int(ys[0]), int(ys[-1]) + 1), slice(int(xs[0]), int(xs[-1]) + 1)
            blend = wy[rs, None] * wx[None, cs]
            coarse_target = regional[:, :, rs, cs].reshape(len(fit), -1)
            detail_target = detail[:, :, rs, cs].reshape(len(fit), -1)

            for mode in sorted(extra_names):
                mixes = sorted({cfg.mix for cfg in settings.values() if cfg.mode == mode})
                for mix in mixes:
                    d = common if mode == "normal" else stack_blocks((common, 1 - mix), (upwind, mix))
                    k, cross, linear, cross_linear = similarity_terms(fit, query, d)
                    for name, cfg in settings.items():
                        if (cfg.mode, cfg.mix) != (mode, mix):
                            continue
                        system, cross_system = k + 0.20 * linear, cross + 0.20 * cross_linear
                        if cfg.phase:
                            k_fit_hour, k_cross_hour = phase_kernels[cfg.phase_width]
                            gate_fit = 1 - cfg.phase + cfg.phase * k_fit_hour
                            gate_cross = 1 - cfg.phase + cfg.phase * k_cross_hour
                            if cfg.phase_linear:
                                system, cross_system = system * gate_fit, cross_system * gate_cross
                            else:
                                system = k * gate_fit + 0.20 * linear
                                cross_system = cross * gate_cross + 0.20 * cross_linear
                        weight = torch.exp2(-ages / cfg.days) * trained_hour
                        weight /= weight.mean()
                        a = alpha * cfg.alpha
                        coarse_coef = solve(cross_system, system, weight, 0.60 * a)
                        detail_coef = solve(cross_system, system, weight, 2.0 * a * cfg.detail)
                        update = coarse_coef @ coarse_target + detail_coef @ detail_target
                        results[name][:, :, rs, cs] += update.reshape(len(query), 4, len(ys), len(xs)) * SCALE * blend
    for prediction in results.values():
        prediction[:, 0].clamp_(0, 100)
    return results


def predict_diurno(fit, query, alpha):
    """Aplica los pesos fijados con abril y mayo antes de evaluar el corte de junio."""
    _, reference = predict_final(fit, query, alpha)
    candidates = candidate_maps(fit, query, alpha, tuple(CONFIGS))
    # Las entradas corresponden a RH, T, U y V en ese orden.
    fraction = torch.tensor([.40, .55, .40, .55]).reshape(1, 4, 1, 1)
    branch = candidates["fase_aguas_arriba"].clone()
    branch[:, 1] = candidates["fase95_estrecha"][:, 1]
    final = (1 - fraction) * reference + fraction * branch
    final[:, 0].clamp_(0, 100)
    return reference, final


# Ramas de la segunda iteración.


@dataclass(frozen=True)
class KernelOption:
    inputs: str
    shrink: float = 0.75
    days: float = 36.0
    phase: float = 0.90
    phase_width: float = 2.2
    other_hours: float = 0.20
    extremes: float = 0.0
    terrain: float = 1.0
    linear_phase: float = 0.0
    season: float = 0.0


def average_maps(x, size):
    return F.avg_pool2d(F.pad(x, (size // 2,) * 4, mode="replicate"), size, stride=1)


def weather_fields():
    g = gfs
    rh, t, u, v = g.unbind(1)
    tc = (t - 273.15).clamp(-45, 45)
    saturation = 6.112 * torch.exp(17.67 * tc / (tc + 243.5))
    vapor = saturation * rh.clamp(0, 100) / 100
    dew = 243.5 * (vapor.clamp_min(.1) / 6.112).log()
    dew /= (17.67 - (vapor.clamp_min(.1) / 6.112).log())
    ux, uy = torch.gradient(u, dim=(2, 1))
    vx, vy = torch.gradient(v, dim=(2, 1))
    return torch.stack((vapor, tc - dew, torch.hypot(u, v), ux - vy, vx + uy), dim=1)


def sample_normalize(fields, fit, weights):
    anomaly = fields - hourly_mean(fields, fit, weights)[hours]
    scale = (anomaly[fit].square() * weights[:, None, None, None]).mean((0, 2, 3)).sqrt()
    return (anomaly / scale.clamp_min(.04)[None, :, None, None]).clamp(-7, 7)


def vectorize(field, block=None):
    if block is not None:
        field = F.adaptive_avg_pool2d(field, block)
    result = field.flatten(1)
    return result / math.sqrt(result.shape[1])


def weather_temporal(z):
    """Combina estados, tendencias y persistencia a escalas de horas y de un día."""
    indices = {offset: lag_at(offset) for offset in (-6, -3, -1, 1, 3, 6, 12, 24)}

    def change(offset):
        row, present = indices[offset]
        return (z[row] - z) * present[:, None, None, None]

    past, _ = indices[24]
    original = z - z[past]
    centered = (
        .34 * change(-1) + .40 * change(-3) + .26 * change(-6),
        .40 * change(1) + .40 * change(3) + .20 * change(6),
    )
    synoptic = (
        (z[indices[6][0]] + z[indices[12][0]]) / 2,
        original,
    )
    return centered, synoptic


def local_wind(x, positions, lag3, avail3, iy, ix):
    current = project(x[:, 2:4], positions)
    wind = project(gfs[:, 2:4], positions).permute(0, 2, 3, 1)
    terrain = sector_terrain(iy, ix)
    aligned = current * terrain[None, :, None, None]
    along = aligned.sum(1, keepdim=True)
    upwind = upstream_patch(x, positions, lag3, avail3, step_lat, step_lon, terrain)
    speed = torch.hypot(wind[..., 0], wind[..., 1])[:, None]
    speed = (speed - speed.mean((2, 3), keepdim=True)) * .25
    return stack_blocks((upwind, .65), (vectorize(along), .25), (vectorize(speed), .10))


def kernel_terms_iter2(x, fit, query):
    left, right = x[fit], x[query]
    dot = left @ left.T
    out = right @ left.T
    mag = left.square().sum(1)
    dist = (mag[:, None] + mag[None] - 2 * dot).clamp_min_(0)
    distance = (right.square().sum(1, keepdim=True) + mag[None] - 2 * out).clamp_min_(0)
    width = dist[::4, ::4].median().clamp_min(.0001)

    def components(d):
        return .42 * torch.exp(-2.0 * d / width) + .29 * torch.exp(-.67 * d / width) + .10 * torch.exp(-.22 * d / width)

    return components(dist), components(distance), dot, out


def supervised_scores(design, fit, weight, target, rank, ridge):
    """Aprende coordenadas de similitud a partir de la covarianza GFS–WRF."""
    x = design - (design[fit] * weight[:, None]).mean(0)
    y = target - (target * weight[:, None]).mean(0)
    weighted = x[fit] * weight[:, None]
    gram = weighted.T @ x[fit] / len(fit)
    covariance = weighted.T @ y / len(fit)
    value, eigenvectors = torch.linalg.eigh(gram)
    inv = (value.clamp_min(0) + gram.diagonal().mean().clamp_min(1e-6) * ridge).rsqrt()
    whitening = (eigenvectors * inv) @ eigenvectors.T
    c = whitening @ covariance
    norm, rot = torch.linalg.eigh(c @ c.T)
    scores = x @ (whitening @ rot[:, -rank:]) * (
        norm[-rank:].clamp_min(1e-10) / norm[-rank:].mean().clamp_min(1e-10)).pow(.18)
    return scores / math.sqrt(rank)


def calibrate_weighted(fit, query, weight):
    w = weight[:, None, None, None]
    g_mean = hourly_mean(gfs, fit, weight)
    w_mean = hourly_mean(wrf, fit, weight)
    raw = gfs[fit]
    g_center = raw - (raw * w).mean((0, 2, 3), keepdim=True)
    std = (g_center.square() * w).mean((0, 2, 3), keepdim=True).sqrt().clamp_min(.01)
    projected = project(g_mean)
    x = (gfs_fine[fit] - projected[hours[fit]]) / std
    y = (wrf[fit] - w_mean[hours[fit]]) / SCALE
    gram = torch.einsum("nchw,ndhw->hwcd", x * w, x) / len(fit)
    rhs = torch.einsum("nchw,ndhw->hwcd", x * w, y) / len(fit)
    beta = torch.linalg.solve(gram + .05 * torch.eye(4), rhs)
    residual = (y - torch.einsum("nchw,hwcd->ndhw", x, beta)).flatten(1)
    xq = (gfs_fine[query] - projected[hours[query]]) / std
    pred = w_mean[hours[query]] + torch.einsum("nchw,hwcd->ndhw", xq, beta) * SCALE
    return weight, g_mean, std, residual, pred


@torch.no_grad()
def kernel_weather_maps(fit, query, alpha, options, clip_rh=True, domain=None, share=.50):
    if domain is None:
        weights, base_mean, _, errors, base = calibrate(fit, query)
    else:
        weights = period_weight(fit) * domain
        weights /= weights.mean()
        weights, base_mean, _, errors, base = calibrate_weighted(fit, query, weights)
    poly = polynomial(fit, torch.cat((fit, query)))
    errors = (1 - share) * errors + share * ((wrf[fit] - poly[:len(fit)]) / SCALE).flatten(1)
    base = (1 - share) * base + share * poly[len(fit):]
    fine = errors.reshape(-1, 4, 70, 35)
    coarse = average_maps(fine, 9)
    detail = fine - coarse
    sq = (gfs[fit] - base_mean[hours[fit]]).square()
    group = F.one_hot(hours[fit], 24).T.float() * weights
    by_hour = ((group @ sq.flatten(1)) / group.sum(1, keepdim=True)).reshape(24, 4, 17, 13)
    by_cell = (sq * weights[:, None, None, None]).mean(0)
    std = (.65 * by_hour[hours] + .35 * by_cell).sqrt().clamp_min(.05)
    z = ((gfs - base_mean[hours]) / std).clamp(-8, 8)

    special = {opt.inputs for opt in options.values()}
    centered, synoptic = weather_temporal(z)
    physics = sample_normalize(weather_fields(), fit, weights)
    global_standard = features(base_mean, std)
    global_center = stack_blocks(
        (vectorize(centered[0], (7, 6)), .55), (vectorize(centered[1], (7, 6)), .45))
    global_synoptic = stack_blocks(
        (vectorize(synoptic[0], (7, 6)), .65), (vectorize(synoptic[1], (6, 5)), .35))

    cosine_fit, cosine_query = clock[fit] @ clock[fit].T, clock[query] @ clock[fit].T
    period = {pw: ((pw * (cosine_fit - 1)).exp(), (pw * (cosine_query - 1)).exp())
              for pw in {opt.phase_width for opt in options.values()}}
    day = date_hour.float() / 24
    age = day[fit].max() - day[fit]
    season_fit = (-((day[fit, None] - day[fit][None, :]) / 24).square()).exp()
    season_query = (-((day[query, None] - day[fit][None, :]) / 24).square()).exp()
    severity = (z[fit, :, 4:13, 2:11].square().mean((1, 2, 3)).sqrt()).clamp(.5, 1.8)
    target_weights = {}
    for name, opt in options.items():
        w = torch.exp2(-age / opt.days) * torch.where(hours[fit] % 3 == 0, 1., opt.other_hours)
        w *= 1 + opt.extremes * (severity - 1)
        if domain is not None:
            w *= domain
        target_weights[name] = w / w.mean()
    l3, avail3 = lag_at(3)
    y, x = torch.meshgrid(torch.linspace(-2 / 16, 2 / 16, 5),
                          torch.linspace(-2 / 12, 2 / 12, 5), indexing="ij")
    offsets = torch.stack((x, y), dim=-1)[None]
    vertical = ((torch.linspace(0, 1, 70) - .22) / .56).clamp(0, 1)
    horizontal = ((torch.linspace(0, 1, 35) - .22) / .56).clamp(0, 1)
    results = {name: base.clone() for name in options}

    supervised = any(mode.startswith("learn_") for mode in special)
    if supervised:
        supervised_global = stack_blocks(
            (vectorize(z, (8, 6)), .37),
            (vectorize(physics, (6, 5)), .20),
            (global_center, .18),
            (global_synoptic, .15), (clock, .10),
        )
        target_climate = hourly_mean(wrf, fit, weights)
        anomaly = (wrf[fit] - target_climate[hours[fit]]) / SCALE
    for iy, rr in enumerate((17, 52)):
        for ix, cc in enumerate((8, 26)):
            pos = (grid[0, rr, cc] + offsets).clamp(-1, 1)
            local = project(z, pos)
            short = (local[lags] * lag_weight[..., None, None]).flatten(1) / math.sqrt(100)
            local_center = stack_blocks((vectorize(project(centered[0], pos)), .55),
                                        (vectorize(project(centered[1], pos)), .45))
            winds = local_wind(z, pos, l3, avail3, iy, ix)
            moist = vectorize(project(torch.cat((z[:, :2], physics[:, :2]), 1), pos))
            thermal = vectorize(torch.cat((z[:, :2], physics[:, :2]), 1), (8, 6))
            raw_wind = vectorize(project(torch.cat((z[:, 2:], physics[:, 2:]), 1), pos))
            descriptors = {
                "center": stack_blocks((global_standard, .37), (short, .32), (local_center, .20), (global_center, .11)),
                "synoptic": stack_blocks((global_standard, .39), (short, .29), (global_synoptic, .24), (winds, .08)),
                "thermo": stack_blocks((global_standard, .21), (short, .19), (moist, .22), (thermal, .23), (local_center, .15)),
                "thermo_past": stack_blocks((global_standard, .23), (short, .19), (moist, .22), (thermal, .23), (global_synoptic, .13)),
                "wind": stack_blocks((global_standard, .30), (short, .19), (raw_wind, .20), (winds, .23), (global_synoptic, .08)),
                "wind_center": stack_blocks((global_standard, .27), (short, .18), (raw_wind, .18), (winds, .19),
                                            (local_center, .08), (global_center, .10)),
            }
            wy, wx = (vertical if iy else 1 - vertical), (horizontal if ix else 1 - horizontal)
            ys, xs = torch.where(wy > 0)[0], torch.where(wx > 0)[0]
            rs = slice(int(ys[0]), int(ys[-1]) + 1)
            cs = slice(int(xs[0]), int(xs[-1]) + 1)
            if supervised:
                candidate_x = stack_blocks((supervised_global, .55), (short, .24),
                                           (local_center, .11), (winds, .10))
                source = anomaly[:, :, rs, cs]
                correction = fine[:, :, rs, cs]
                target = torch.cat((F.adaptive_avg_pool2d(source, (5, 4)),
                                    F.adaptive_avg_pool2d(correction, (5, 4)) * .75), dim=1)
                low = supervised_scores(candidate_x, fit, weights, target.flatten(1), 12, .44)
                broad = supervised_scores(candidate_x, fit, weights, target.flatten(1), 25, .28)
                descriptors.update(
                    learn_low=stack_blocks((descriptors["wind_center"], .63), (low, .37)),
                    learn_broad=stack_blocks((descriptors["wind_center"], .53), (broad, .47)),
                    learn_focus=stack_blocks((descriptors["wind_center"], .28), (low, .72)),
                )
                maturity = min(1., max(.25, (len(fit) - 420) / 1830))
                if "learn_adaptive" in special:
                    fraction = .58 * maturity
                    descriptors["learn_adaptive"] = stack_blocks(
                        (descriptors["wind_center"], 1 - fraction), (broad, fraction))
                for mode, variables in (("learn_heat", [0, 1]), ("learn_wind", [2, 3])):
                    if mode not in special:
                        continue
                    area_base = F.adaptive_avg_pool2d(source[:, variables], (6, 4))
                    area_res = F.adaptive_avg_pool2d(correction[:, variables], (6, 4))
                    response = torch.cat((area_base, area_res * .62), dim=1).flatten(1)
                    specialized = supervised_scores(candidate_x, fit, weights, response, 18, .33)
                    fraction = .60 * maturity
                    descriptors[mode] = stack_blocks((descriptors["wind_center"], 1 - fraction),
                                                     (specialized, fraction))
            region = coarse[:, :, rs, cs].reshape(len(fit), -1)
            local_detail = detail[:, :, rs, cs].reshape(len(fit), -1)
            blend = wy[rs, None] * wx[None, cs]

            for group_name in sorted(special):
                k, cross, linear, cross_linear = kernel_terms_iter2(descriptors[group_name], fit, query)
                for name, opt in options.items():
                    if opt.inputs != group_name:
                        continue
                    pf, pq = period[opt.phase_width]
                    kfit = k * (1 - opt.phase + opt.phase * pf) + .19 * linear * (1 - opt.linear_phase + opt.linear_phase * pf)
                    kquery = cross * (1 - opt.phase + opt.phase * pq) + .19 * cross_linear * (1 - opt.linear_phase + opt.linear_phase * pq)
                    if opt.season:
                        kfit *= 1 - opt.season + opt.season * season_fit
                        kquery *= 1 - opt.season + opt.season * season_query
                    a = alpha * opt.shrink
                    regional = solve(kquery, kfit, target_weights[name], .55 * a) @ region
                    small = solve(kquery, kfit, target_weights[name], 2.0 * a * opt.terrain) @ local_detail
                    results[name][:, :, rs, cs] += (regional + small).reshape(len(query), 4, len(ys), len(xs)) * SCALE * blend
    if clip_rh:
        for pred in results.values():
            pred[:, 0].clamp_(0, 100)
    return results


KERNEL_OPTIONS = {
    'viento_vectorial_centrado': KernelOption('wind_center', 0.66, 44, 0.92, 2.8, 0.27, 0.2, 0.76, 0.14),
}


DIRECT_OPTIONS = {
    'supervisado_25': KernelOption('learn_broad', 0.73, 45, 0.92, 2.7, 0.24, 0.17, 0.8),
    'supervisado_enfocado_ajustado': KernelOption('learn_focus', 0.47, 34, 0.94, 3.2, 0.24, 0.1, 0.55),
    'subespacio_calor_trihorario': KernelOption('learn_heat', 0.63, 42, 0.96, 3.2, 0.04, 0.1, 0.71),
    'subespacio_viento_suave': KernelOption('learn_wind', 1.21, 56, 0.89, 2.2, 0.36, 0.18, 0.95),
}


RIDGE_OPTIONS = {
    'ridge_centrada_debil': ('center', 0.065, 36, 0.24, 0.0),
}


def features_ridge(fit, rows):
    w = period_weight(fit)
    z = sample_normalize(gfs, fit, w)
    phys = sample_normalize(weather_fields(), fit, w)
    current = z[rows]
    zonal, meridional = torch.gradient(current, dim=(3, 2))
    context = F.avg_pool2d(current, 5, stride=1, padding=2, count_include_pad=False)
    centered, synoptic = weather_temporal(z)
    return torch.cat((current, phys[rows], zonal, -meridional, context,
                      centered[1][rows], synoptic[0][rows], synoptic[1][rows],
                      centered[0][rows]), dim=1)


def construct_design(q, b, wind, east, north, phase):
    physical = wind * REF[2:][None, None]
    along = physical[..., :1] * east + physical[..., 1:] * north
    cross = -physical[..., :1] * north + physical[..., 1:] * east
    core = torch.cat((q[..., :4], b), dim=-1)
    nonlinear = torch.cat((core.square().clamp_max(16), along.clamp_min(0), along.clamp_max(0),
                           cross, (q[..., :1] * q[..., 1:2]).clamp(-8, 8)), dim=-1)
    clock_features = torch.cat((phase, phase[..., :1] * phase[..., 1:],
                               phase[..., :1].square() - phase[..., 1:].square()), dim=-1)
    periodic = torch.cat((core * phase[..., :1], core * phase[..., 1:],
                          along * phase, cross * phase,
                          clock_features.expand(len(q), -1, -1)), dim=-1)
    return torch.cat((core, q[..., 4:], nonlinear, periodic), dim=-1)


@torch.no_grad()
def ridge_weather_maps(fit, query, options):
    c_fit, c_query, _, _ = coarse_stage(fit, query, .80)
    n = len(fit)
    rows = torch.cat((fit, query))
    fields = features_ridge(fit, rows)
    wrf_fit = wrf[fit]
    w_clim = period_weight(fit)
    wrf_mean = hourly_mean(wrf, fit, w_clim)
    coarse = F.interpolate(torch.cat((c_fit, c_query)), (70, 35), mode="bilinear", align_corners=False)
    climate_large = F.interpolate(F.avg_pool2d(wrf_mean, 5), (70, 35), mode="bilinear", align_corners=False)
    coarse_anomaly = (coarse - climate_large[hours[rows]]) / SCALE
    anchor = wrf_mean[hours[rows]] + coarse_anomaly * SCALE
    target = ((wrf_fit - anchor[:n]) / SCALE).flatten(2)
    base_flat = coarse_anomaly.flatten(2)
    physical_wind = (coarse[:, 2:4] / SCALE[:, 2:4]).flatten(2)
    ty, tx = torch.gradient(topo, dim=(0, 1))
    magnitude = torch.hypot(tx, ty).clamp_min(10)
    east = (tx / magnitude).flatten()[:, None, None]
    north = (ty / magnitude).flatten()[:, None, None]
    phase = clock[rows][None]
    positions = grid.reshape(1, 2450, 1, 2)
    weights = {}
    age = (date_hour[fit].max() - date_hour[fit]).float() / 24
    extremes = fields[:n, :4].square().mean((1, 2, 3)).sqrt().clamp(.5, 1.8)
    for name, (_, _, days, alternate, balance) in options.items():
        w = torch.exp2(-age / days) * torch.where(hours[fit] % 3 == 0, 1., alternate)
        w *= 1 + balance * (extremes - 1)
        w /= w.mean()
        weights[name] = w[None, :, None]
    batch_results = {name: [] for name in options}

    for start in range(0, 2450, 96):
        end = min(2450, start + 96)
        q = project(fields, positions[:, start:end]).squeeze(-1).permute(2, 0, 1)
        design = {}
        modes = {option[0] for option in options.values()}
        b = base_flat[:, :, start:end].permute(2, 0, 1)
        wind = physical_wind[:, :, start:end].permute(2, 0, 1)
        if "short" in modes:
            design["short"] = construct_design(q[..., :25], b, wind, east[start:end], north[start:end], phase)
        if "past" in modes:
            design["past"] = construct_design(q[..., :33], b, wind, east[start:end], north[start:end], phase)
        if "center" in modes:
            design["center"] = construct_design(q, b, wind, east[start:end], north[start:end], phase)
        residual = target[:, :, start:end].permute(2, 0, 1)
        for name, (mode, alpha, _, _, _) in options.items():
            a = design[mode][:, :n]
            w = weights[name]
            mean = (a * w).mean(1, keepdim=True)
            standard = (((a - mean).square() * w).mean(1, keepdim=True)).sqrt().clamp_min(.12)
            fitted = (a - mean) / standard * w.sqrt()
            target_mean = (residual * w).mean(1, keepdim=True)
            gram = fitted.transpose(1, 2) @ fitted / n
            gram.diagonal(dim1=-2, dim2=-1).add_(alpha)
            rhs = fitted.transpose(1, 2) @ ((residual - target_mean) * w.sqrt()) / n
            beta = torch.linalg.solve(gram, rhs)
            predicted = ((design[mode][:, n:] - mean) / standard) @ beta + target_mean
            batch_results[name].append(predicted)
    outputs = {}
    for name, layers in batch_results.items():
        residual = torch.cat(layers).permute(1, 2, 0).reshape(-1, 4, 70, 35)
        prediction = anchor[n:] + residual * SCALE
        prediction[:, 0].clamp_(0, 100)
        outputs[name] = prediction
    return outputs


TEMPORAL_OPTIONS = {
    'filtro_dos_lados': ((-2, -1, 1, 2), (0.1, 0.22, 0.22, 0.1), 0),
}


def temporal_weather_maps(fit, query, alpha, options):
    tested_hours = {k for offsets, _, _ in options.values() for k in offsets}
    rows_by_offset = {k: lag_at(-k)[0][query] for k in tested_hours}
    expanded = torch.cat((query, *rows_by_offset.values())).unique()
    name = "viento_vectorial_centrado"
    dense_pred = kernel_weather_maps(fit, expanded, alpha, {name: KERNEL_OPTIONS[name]})[name]
    mean = hourly_mean(wrf, fit, period_weight(fit))
    anomaly = dense_pred - mean[hours[expanded]]
    at_time = torch.searchsorted(expanded, query)
    anchor = anomaly[at_time]
    differences = {k: anomaly[torch.searchsorted(expanded, rows)] - anchor for k, rows in rows_by_offset.items()}
    result = {"sin_filtro": dense_pred[at_time]}
    for name, (offsets, weight, spatial) in options.items():
        update = sum(differences[k] * v for k, v in zip(offsets, weight))
        if spatial > 0:
            update = update - average_maps(update, spatial)
        elif spatial < 0:
            update = average_maps(update, -spatial)
        candidate = result["sin_filtro"] + update
        candidate[:, 0].clamp_(0, 100)
        result[name] = candidate
    return result


ADAPT_OPTIONS = {
    'ancla_lineal': ('viento_vectorial_centrado', 0.0, 0.0, 1.0),
}


def corpus_balance(fit, query):
    """Estima una razón de densidades del GFS con regresión logística regularizada."""
    w = period_weight(fit)
    z = sample_normalize(gfs, fit, w)
    phys = sample_normalize(weather_fields(), fit, w)
    # La proyección agrega el clima regional sin perder la dirección zonal y meridional.
    outputs = []
    for field in (z, phys):
        pooled = F.avg_pool2d(field, 3, stride=3, ceil_mode=False)
        local = project(field, grid[:, 4::14, 3::9])
        outputs.extend((pooled.flatten(1), local.flatten(1)))
    x = torch.cat(outputs, dim=1)
    origin = x[fit]
    mean = (origin * w[:, None]).mean(0)
    std = ((origin - mean).square() * w[:, None]).mean(0).sqrt().clamp_min(.15)
    x = ((x[torch.cat((fit, query))] - mean) / std).clamp(-5, 5)
    _, s, rotation = torch.pca_lowrank(x, q=24, center=False, niter=5)
    x = (x @ rotation * (s / s[0]).clamp_min(.12).rsqrt() / 4)
    x = torch.cat((torch.ones(len(x), 1), x), dim=1)
    n = len(fit)
    target = torch.cat((torch.zeros(n), torch.ones(len(query))))
    points = torch.cat((w / n, torch.full((len(query),), 1 / len(query)))) * .5
    beta = torch.zeros(x.shape[1])
    reg = torch.eye(len(beta)) * .14
    reg[0, 0] = .005
    for _ in range(12):
        prob = (x @ beta).sigmoid()
        doubly = prob * (1 - prob) * points
        hess = (x.T * doubly) @ x + reg
        step = torch.linalg.solve(hess, x.T @ ((prob - target) * points) + reg @ beta)
        beta -= step
        if step.norm() < .0001:
            break
    return (x[:n] @ beta).clamp(-1.4, 1.4).exp()


def adapt_weather_maps(fit, query, alpha, options):
    ratio = None
    if any(strength for _, strength, _, _ in options.values()):
        torch.manual_seed(4222)
        ratio = corpus_balance(fit, query)
    output = {}
    for name, (variant, strength, share, cap) in options.items():
        balance = ratio.pow(strength).clamp(1 / cap, cap) if strength else None
        output.update(kernel_weather_maps(fit, query, alpha, {name: KERNEL_OPTIONS[variant]}, domain=balance, share=share))
    return output


THERMO_OPTIONS = {
    'conservar_vapor_ridge': ('ridge_centrada_debil', 'supervisado_25', 'rocio', 0.57),
}


def recombine_thermo(pred, temp, mode, fraction):
    def vapor(t):
        c = np.clip(t, 230, 330) - 273.15
        return np.exp(17.67 * c / (c + 243.5))

    original = pred[:, 1]
    target = (1 - fraction) * original + fraction * temp[:, 1]
    result = pred.copy()
    if mode == "rocio":
        humidity = pred[:, 0] * vapor(original) / vapor(target)
    else:
        ratio = np.log(vapor(original) * np.clip(pred[:, 0], .9, 100) / 100)
        dew = original * 0 + 273.15 + 243.5 * ratio / (17.67 - ratio)
        humidity = 100 * vapor(dew + target - original) / vapor(target)
    result[:, 0] = np.clip(humidity, 0, 100)
    result[:, 1] = target
    return result


BLEND_WEIGHTS = {
    'RH': {
        'ramas': ['diurno', 'subespacio_calor_trihorario', 'conservar_vapor_ridge'],
        'global': [0.44999999999999996, 0.4, 0.15],
        'celda': [
            [[0.458707659584, 0.403783278627, 0.137509061789], [0.475401278611, 0.370516234326, 0.154082487063], [0.475209114181, 0.372639702596, 0.152151183223]],
            [[0.412479809047, 0.387615991201, 0.199904199752], [0.411946568637, 0.359069609488, 0.228983821875], [0.425567345816, 0.354735219191, 0.219697434993]],
            [[0.36485708896, 0.39586128421, 0.23928162683], [0.368865576907, 0.363347803768, 0.267786619325], [0.358386663034, 0.375800743347, 0.265812593619]],
            [[0.320800489722, 0.413551639757, 0.26564787052], [0.353930928591, 0.36259671077, 0.28347236064], [0.345719877541, 0.388092719033, 0.266187403426]],
            [[0.290198229499, 0.433703406628, 0.276098363872], [0.350125516516, 0.375532898907, 0.274341584577], [0.366768996742, 0.398778832822, 0.234452170436]],
            [[0.341837390098, 0.428471298737, 0.229691311164], [0.40074608325, 0.374762418184, 0.224491498567], [0.447866058164, 0.365116374664, 0.187017567172]],
            [[0.364397948953, 0.430719252574, 0.204882798473], [0.418097873555, 0.396649881526, 0.18525224492], [0.442851670911, 0.382730583663, 0.174417745427]],
            [[0.381552129473, 0.421484595114, 0.196963275413], [0.417734466926, 0.396971809782, 0.185293723292], [0.426739137939, 0.390368964288, 0.182891897773]],
        ],
    },
    'T': {
        'ramas': ['diurno', 'supervisado_enfocado_ajustado', 'conservar_vapor_ridge'],
        'global': [0.33749999999999997, 0.25, 0.41250000000000003],
        'celda': [
            [[0.333704928498, 0.292881636783, 0.373413434719], [0.297446910261, 0.291707993346, 0.410845096393], [0.29600019153, 0.270880563387, 0.433119245083]],
            [[0.313461130722, 0.326303965819, 0.360234903459], [0.321862017708, 0.269073507368, 0.409064474925], [0.325875346601, 0.270009447121, 0.404115206278]],
            [[0.285596532342, 0.310140746739, 0.404262720919], [0.33060801053, 0.255661416399, 0.41373057307], [0.3372326259, 0.247732452549, 0.41503492155]],
            [[0.210432746867, 0.285389474089, 0.504177779043], [0.266343901563, 0.289022574883, 0.444633523553], [0.285789187674, 0.276655734111, 0.437555078215]],
            [[0.136167519127, 0.304724285553, 0.55910819532], [0.211464635451, 0.336037105754, 0.452498258795], [0.230729703315, 0.321981131053, 0.447289165633]],
            [[0.128022731237, 0.377827152788, 0.494150115976], [0.262158184395, 0.330711422853, 0.407130392752], [0.280303229309, 0.346923326921, 0.37277344377]],
            [[0.156430644736, 0.404377996267, 0.439191358997], [0.278579562509, 0.339017370495, 0.382403066996], [0.277700398894, 0.33156686138, 0.390732739726]],
            [[0.214518062065, 0.354843746437, 0.430638191499], [0.289046791898, 0.309487323781, 0.401465884322], [0.271675934663, 0.291978568699, 0.436345496638]],
        ],
    },
    'U': {
        'ramas': ['diurno', 'filtro_dos_lados', 'subespacio_viento_suave'],
        'global': [0.36, 0.4, 0.24],
        'celda': [
            [[0.490096809272, 0.349217834621, 0.160685356107], [0.471010754543, 0.365253437562, 0.163735807895], [0.487842233303, 0.366909450582, 0.145248316115]],
            [[0.414936781872, 0.372241379274, 0.212821838855], [0.368108718852, 0.414400479024, 0.217490802123], [0.354694635074, 0.416193025318, 0.229112339608]],
            [[0.449056378102, 0.296529707561, 0.254413914337], [0.407371293253, 0.348140865377, 0.24448784137], [0.368643451831, 0.369206246046, 0.262150302123]],
            [[0.398826135521, 0.335353704498, 0.265820159981], [0.400411348364, 0.363611178115, 0.235977473521], [0.357172648937, 0.375599415315, 0.267227935748]],
            [[0.25162643657, 0.452056069621, 0.296317493808], [0.258871320664, 0.436805713594, 0.304322965742], [0.199019807204, 0.448299911161, 0.352680281636]],
            [[0.215539668358, 0.425621059741, 0.358839271901], [0.170283988539, 0.453091854238, 0.376624157224], [0.11200611417, 0.469746962154, 0.418246923676]],
            [[0.221146485836, 0.400978110152, 0.377875404012], [0.159458179878, 0.460045758689, 0.380496061433], [0.155223889064, 0.497357689392, 0.347418421544]],
            [[0.323747098038, 0.417034593176, 0.259218308786], [0.294268467324, 0.431805182663, 0.273926350013], [0.293994813676, 0.465428069404, 0.24057711692]],
        ],
    },
    'V': {
        'ramas': ['diurno', 'subespacio_viento_suave', 'ancla_lineal'],
        'global': [0.5625, 0.1875, 0.25],
        'celda': [
            [[0.539300066872, 0.114176954386, 0.346522978741], [0.533476527223, 0.120755679135, 0.345767793641], [0.5100673843, 0.0870765077832, 0.402856107916]],
            [[0.507352873477, 0.145050948529, 0.347596177995], [0.502205312829, 0.138333618826, 0.359461068345], [0.506165080803, 0.138641894788, 0.35519302441]],
            [[0.53061473133, 0.19218307594, 0.27720219273], [0.517913924479, 0.18002447104, 0.302061604481], [0.524277752746, 0.177156327835, 0.29856591942]],
            [[0.535312696858, 0.213222516617, 0.251464786526], [0.518779624436, 0.182817187514, 0.298403188049], [0.534439778391, 0.166082447718, 0.299477773891]],
            [[0.470675037577, 0.230574961761, 0.298750000662], [0.457674393285, 0.219510212076, 0.322815394639], [0.473251855788, 0.221302588309, 0.305445555902]],
            [[0.357415289741, 0.336612788926, 0.305971921333], [0.37431067374, 0.293733077012, 0.331956249248], [0.362711651859, 0.288187790768, 0.349100557373]],
            [[0.381121511307, 0.383453797888, 0.235424690805], [0.395812969155, 0.332502099578, 0.271684931267], [0.384820834778, 0.312322760528, 0.302856404694]],
            [[0.444673602575, 0.324698150312, 0.230628247113], [0.439596980939, 0.282607376613, 0.277795642447], [0.412049049124, 0.260297454894, 0.327653495983]],
        ],
    },
}


LOCAL_STRENGTH = 1.0


def predict_branches(fit, query, alpha, current):
    predictions = {"diurno": current}
    predictions.update(kernel_weather_maps(fit, query, alpha, DIRECT_OPTIONS))
    predictions.update(ridge_weather_maps(fit, query, RIDGE_OPTIONS))
    predictions.update(temporal_weather_maps(fit, query, alpha, TEMPORAL_OPTIONS))
    predictions.update(adapt_weather_maps(fit, query, alpha, ADAPT_OPTIONS))
    for name, (humidity, temperature, mode, frac) in THERMO_OPTIONS.items():
        adjusted = recombine_thermo(predictions[humidity].numpy(), predictions[temperature].numpy(), mode, frac)
        predictions[name] = torch.from_numpy(adjusted)
    return predictions


def blend_selected(predictions, query):
    z = topo.numpy().ravel()
    lower, median, upper = np.quantile(z, [.18, .50, .82])
    low = np.clip((median - z) / (median - lower), 0, 1)
    high = np.clip((z - median) / (upper - median), 0, 1)
    elevation = np.stack((low, 1 - low - high, high)).astype(np.float32)
    hour = (hours[query] // 3).numpy()
    forecasts = np.empty_like(predictions["diurno"].numpy())
    for i, variable in enumerate(COLS):
        spec = BLEND_WEIGHTS[variable]
        default = np.asarray(spec["global"])
        local = np.asarray(spec["celda"])[hour]
        weight = (1 - LOCAL_STRENGTH) * default + LOCAL_STRENGTH * local
        weight = np.einsum("trc,rp->tcp", weight, elevation).astype(np.float32)
        view = np.stack([predictions[name][:, i].numpy().reshape(len(hour), -1)
                         for name in spec["ramas"]], axis=1)
        forecasts[:, i] = (view * weight).sum(1).reshape(len(hour), 70, 35)
    forecasts[:, 0] = forecasts[:, 0].clip(0, 100)
    return torch.from_numpy(forecasts)


def predict_contextual(fit, query, alpha):
    _, current = predict_diurno(fit, query, alpha)
    return current, blend_selected(predict_branches(fit, query, alpha, current), query)


# Tercera ronda: incertidumbre, relieve y calibración temporal.


TERRAIN_TRIALS = {
    'solar_45': ('solar', 0.45, 0.95),
    'fisica_36': ('full', 0.36, 0.72),
    'calor_sin_viento': ('heat', 0.35, 0.9),
}


def terrain_directional():
    """Escanea elevación angular en el DEM a distancias de 3 a 24 km."""
    n_sector = 16
    phi = torch.arange(n_sector) * (2 * math.pi / n_sector)
    theta = torch.stack((phi.cos(), phi.sin()), dim=1)
    y, x = torch.meshgrid(torch.linspace(-1, 1, 70), torch.linspace(-1, 1, 35), indexing="ij")
    xy = torch.stack((x, y), dim=-1)
    radius = torch.tensor([1.0, 2.0, 3.0, 5.0, 8.0])
    delta = (theta[None] * radius[:, None, None]) * torch.tensor([2 / 34, 2 / 69])
    xy = xy + delta[:, :, None, None, :]
    elevation = F.grid_sample(topo[None, None].expand(len(radius)*n_sector, -1, -1, -1),
                              xy.flatten(0, 1), padding_mode="border", align_corners=True)
    dy = (elevation[:, 0].reshape(len(radius), n_sector, 70, 35) - topo[None, None])
    slope = dy / (3_000 * radius[:, None, None, None])
    exposure = slope.amax(0).clamp(-.4, .4)
    short = slope[:3].mean(0).clamp(-.4, .4)
    tpi = [
        (topo - average_maps(topo[None, None], window)[0, 0]) / 600
        for window in (5, 11)
    ]
    return theta, exposure, short, torch.stack(tpi)


def sun_direction(rows):
    """Dirección solar aproximada a partir del día del año y las coordenadas oficiales."""
    year_days = torch.from_numpy(dates.dayofyear.to_numpy(copy=True)).float()[rows]
    declination = .409 * torch.sin(2 * math.pi * (year_days - 81) / 365.25)
    lon = wrf_lon[None, :]
    lat = wrf_lat[:, None] * (math.pi / 180)
    angle = ((hours[rows, None, None].float() - 12) * 15 + lon[None]) * (math.pi / 180)
    d = declination[:, None, None]
    east = -d.cos() * angle.sin()
    north = d.sin() * lat.cos() - d.cos() * angle.cos() * lat.sin()
    up = d.sin() * lat.sin() + d.cos() * angle.cos() * lat.cos()
    return torch.stack((east.expand_as(up), north, up), dim=1)


def atmosphere_fields(fit, rows):
    w = period_weight(fit)
    z = sample_normalize(gfs, fit, w)
    physical = sample_normalize(weather_fields(), fit, w)
    recent, synoptic = weather_temporal(z)
    derivative_x, derivative_y = torch.gradient(z, dim=(3, 2))
    ensemble = [z[rows], physical[rows], derivative_x[rows],
                -derivative_y[rows], recent[0][rows], recent[1][rows],
                synoptic[0][rows], synoptic[1][rows]]
    return torch.cat(ensemble, dim=1)


def dynamic_topography(wind, sun, theta, barrier, slope, tpi):
    """Flujo a barlovento, canalización, insolación potencial y proxy de valle frío."""
    unit = wind / torch.linalg.vector_norm(wind, dim=-1, keepdim=True).clamp_min(.3)
    similarity = (-unit @ theta.T * 12).softmax(dim=-1)
    advance = (similarity * barrier[:, None]).sum(-1, keepdim=True) * 5
    surface = (similarity * slope[:, None]).sum(-1, keepdim=True) * 5
    axis = ((unit @ theta.T).square() * slope[:, None]).mean(-1, keepdim=True) * 8
    speed = torch.linalg.vector_norm(wind, dim=-1, keepdim=True)
    flow = torch.cat((advance, surface, axis, speed * advance, speed * surface,
                      (speed * axis), wind * advance, wind * surface), dim=-1)

    direction = sun[..., :2]
    direction = direction / torch.linalg.vector_norm(direction, dim=-1, keepdim=True).clamp_min(.01)
    illumination = (direction @ theta.T * 16).softmax(dim=-1)
    horizon = (illumination * barrier[:, None]).sum(-1, keepdim=True).atan()
    grade = (illumination * slope[:, None]).sum(-1, keepdim=True)
    h = sun[..., 2:3]
    angles = (h - grade * (1 - h.square()).clamp_min(0).sqrt()).clamp(0, 1)
    visible = ((h.clamp(-1, 1).asin() - horizon) * 13).sigmoid()
    radiation = h.clamp_min(0) + .65 * (visible * angles - h.clamp_min(0))
    shade = radiation - h.clamp_min(0)
    valley = (-tpi[:, None]).clamp(0, 3) * (1 - h.clamp(0, 1))
    cold = valley / (1 + speed.square())
    thermo = torch.cat((radiation, shade, cold, cold * advance, shade * speed), dim=-1)
    return flow, thermo


@torch.no_grad()
def terrain_ridge(fit, query, trials):
    rows = torch.cat((fit, query))
    n = len(fit)
    c_train, c_query, _, _ = coarse_stage(fit, query, .8)
    fine = F.interpolate(torch.cat((c_train, c_query)), size=(70, 35), mode="bilinear", align_corners=False)
    climate = hourly_mean(wrf, fit, period_weight(fit))
    smooth = F.interpolate(F.avg_pool2d(climate, 5), size=(70, 35), mode="bilinear", align_corners=False)
    prior = fine + (climate - smooth)[hours[rows]]
    b = ((prior - climate[hours[rows]]) / SCALE).flatten(2)
    target = ((wrf[fit] - prior[:n]) / SCALE).flatten(2)
    weather = atmosphere_fields(fit, rows)
    theta, rugged, directional, local_height = terrain_directional()
    solar = sun_direction(rows).flatten(2)
    pos = grid.reshape(1, 2450, 1, 2)
    phase = clock[rows][None]
    # Moderada preferencia por las horas evaluadas y por datos recientes.
    weight = (period_weight(fit) * .86 + .14).sqrt()[None, :, None]
    packs = {name: [] for name in trials}
    physical_names = {spec[0] for spec in trials.values()}

    for start in range(0, 2450, 96):
        end = min(start + 96, 2450)
        index = slice(start, end)
        x = project(weather, pos[:, index]).squeeze(-1).permute(2, 0, 1)
        c = b[:, :, index].permute(2, 0, 1)
        bx = torch.cat((x[..., :4], c), dim=-1)
        y = target[:, :, index].permute(2, 0, 1)
        base = torch.cat((bx, x[..., 4:17], bx.square().clamp_max(9),
                          bx * phase[..., :1], bx * phase[..., 1:]), dim=-1)
        options = {"basic": (base, base.shape[-1])}
        if physical_names - {"basic"}:
            wind = (fine[:, 2:, :, :].flatten(2)[:, :, index] / 3).permute(2, 0, 1)
            s = solar[:, :, index].permute(2, 0, 1)
            f, th = dynamic_topography(wind, s, theta, rugged.flatten(1)[:, index].T,
                                        directional.flatten(1)[:, index].T, local_height.flatten(1)[:, index].T)
            wind_extra = torch.cat((f, f[..., :5] * phase[..., :1], f[..., :5] * phase[..., 1:]), dim=-1)
            heat_extra = torch.cat((th, th[..., :3] * bx[..., 1:2],
                                    th[..., :3] * x[..., 4:5], th[..., 3:5] * bx[..., 4:5]), dim=-1)
            options["terrain"] = (torch.cat((base, wind_extra), dim=-1), base.shape[-1])
            options["solar"] = (torch.cat((base, heat_extra), dim=-1), base.shape[-1])
            options["heat"] = (torch.cat((base[..., :24], heat_extra), dim=-1), 24)
            options["full"] = (torch.cat((base, wind_extra, heat_extra, x[..., 17:]), dim=-1), base.shape[-1])
        mean_y = (y * weight.square()).mean(1, keepdim=True)
        rhs = (y - mean_y) * weight
        for mode in physical_names:
            x, n_base = options[mode]
            center = (x[:, :n] * weight.square()).mean(1, keepdim=True)
            spread = ((x[:, :n] - center).square() * weight.square()).mean(1, keepdim=True).sqrt().clamp_min(.12)
            scaled = (x - center) / spread
            f = scaled[:, :n] * weight
            gram = f.transpose(1, 2) @ f / n
            rhs_local = f.transpose(1, 2) @ rhs / n
            for name, (selected_mode, strength, shrink) in trials.items():
                if selected_mode != mode:
                    continue
                reg = torch.full((x.shape[-1],), strength)
                reg[n_base:] *= shrink
                beta = torch.linalg.solve(gram + torch.diag(reg), rhs_local)
                packs[name].append(scaled[:, n:] @ beta + mean_y)
    result = {name: prior[n:] + torch.cat(layers).permute(1, 2, 0).reshape(-1, 4, 70, 35) * SCALE
              for name, layers in packs.items()}
    for p in result.values():
        p[:, 0].clamp_(0, 100)
    return result


PRIORITY_TRIALS = {
    'prioridades_12': ('full', 12, 0.43, 2.6, 0.78, 1.7, 45, 0.25),
    'persistencia_suave': ('day', 30, 0.38, 2.6, 1.35, 1.9, 60, 0.28),
}


def daily_gfs_features(z):
    ids = torch.stack([lag_at(i)[0] for i in (-18, -12, -6, -3, 0, 3, 6, 12, 18, 24)], 1)
    values = z[ids]
    daily = (values[:, 1] + values[:, 2] + values[:, 4] + values[:, 6] + values[:, 7]) / 5
    tendency = (.25 * (values[:, 0] - values[:, 8]) + .45 * (values[:, 1] - values[:, 7]) +
                .30 * (values[:, 2] - values[:, 6]))
    previous = values[:, 4] - values[:, 9]
    return torch.cat((daily, tendency, previous), 1)


def terrain_features_priority(z):
    l3, available = lag_at(3)
    positions = grid[:, 4::8, 3::5]
    wind = project(gfs[:, 2:4], positions).permute(0, 2, 3, 1)
    delta = wind * wind.new_tensor((-step_lon, step_lat))
    source = (positions + delta.clamp(-.24, .24)).clamp(-1, 1)
    upstream = F.grid_sample(z[l3], source, padding_mode="border", align_corners=True)
    upstream *= available[:, None, None, None]
    return upstream


def kernel_priority(x, fit, query):
    left = x[fit]
    right = x[query]
    gram = left @ left.T
    out = right @ left.T
    diagonal = gram.diagonal()
    dist = (diagonal[:, None] + diagonal[None] - 2 * gram).clamp_min_(0)
    cross = (right.square().sum(1)[:, None] + diagonal[None] - 2 * out).clamp_min_(0)
    median = dist[::5, ::5].median().clamp_min(.0001)

    def radial(d):
        return .44 * torch.exp(-2.2 * d / median) + .30 * torch.exp(-.76 * d / median) + .12 * torch.exp(-.26 * d / median)
    return radial(dist), radial(cross), gram, out


@torch.no_grad()
def priority_maps(fit, query, alpha, trials):
    basics = {option[0] for option in trials.values()}
    weights, mean, _, error, base = calibrate(fit, query)
    linear = polynomial(fit, torch.cat((fit, query)))
    residual = (.55 * error + .45 * ((wrf[fit] - linear[:len(fit)]) / SCALE).flatten(1)).reshape(-1, 4, 70, 35)
    base = .55 * base + .45 * linear[len(fit):]
    wide = average_maps(residual, 9)
    detail = residual - wide
    z = sample_normalize(gfs, fit, weights)
    ph = sample_normalize(weather_fields(), fit, weights)
    close, far = weather_temporal(z)
    daily = daily_gfs_features(z)
    lagged = (z[lags] * lag_weight[..., None, None]).flatten(1, 2)
    exposure = terrain_features_priority(z)
    normal = (wrf[fit] - hourly_mean(wrf, fit, weights)[hours[fit]]) / SCALE
    result = {name: base.clone() for name in trials}
    phase_fit = clock[fit] @ clock[fit].T - 1
    phase_query = clock[query] @ clock[fit].T - 1
    time_gates = {width: (torch.exp(width * phase_fit), torch.exp(width * phase_query))
                  for width in {t[3] for t in trials.values()}}
    age = (date_hour[fit].max() - date_hour[fit]).float() / 24
    balancing = {name: torch.exp2(-age / trial[6]) * torch.where(hours[fit] % 3 == 0, 1., trial[7])
                 for name, trial in trials.items()}
    # Parches locales con transición suave entre los cuatro sectores.
    yy, xx = torch.meshgrid(torch.linspace(-2 / 16, 2 / 16, 5),
                            torch.linspace(-2 / 12, 2 / 12, 5), indexing="ij")
    offsets = torch.stack((xx, yy), dim=-1)[None]
    wy = ((torch.linspace(0, 1, 70) - .23) / .54).clamp(0, 1)
    wx = ((torch.linspace(0, 1, 35) - .23) / .54).clamp(0, 1)

    for i, row in enumerate((17, 52)):
        for j, col in enumerate((8, 26)):
            f_y, f_x = (wy if i else 1 - wy), (wx if j else 1 - wx)
            py, px = torch.where(f_y > 0)[0], torch.where(f_x > 0)[0]
            rs, cs = slice(int(py[0]), int(py[-1]) + 1), slice(int(px[0]), int(px[-1]) + 1)
            blend = f_y[rs, None] * f_x[None, cs]
            position = (grid[0, row, col] + offsets).clamp(-1, 1)
            loc = project(lagged, position)
            local_direction = project(torch.cat((close[0], close[1], far[0]), 1), position)
            loc_phys = project(ph, position)
            low_truth = F.adaptive_avg_pool2d(normal[:, :, rs, cs], (5, 4))
            low_error = F.adaptive_avg_pool2d(residual[:, :, rs, cs], (5, 4))
            for group, variables in enumerate(((0, 1), (2, 3))):
                focus = list(variables)
                broad = [0, 1, 2, 3]
                channels = [x + 4*k for k in range(3) for x in focus]
                derived = [0, 1] if group == 0 else [2, 3, 4]
                raw = stack_blocks((vectorize(z[:, focus], (6, 5)), .25),
                                   (vectorize(z, (6, 5)), .17),
                                   (vectorize(loc[:, channels]), .46),
                                   (vectorize(loc), .12))
                meteorology = stack_blocks((vectorize(ph[:, derived], (6, 5)), .5),
                                           (vectorize(loc_phys[:, derived]), .5))
                dynamic = stack_blocks((vectorize(local_direction[:, channels]), .68),
                                       (vectorize(torch.cat(close, 1), (5, 4)), .32))
                day = vectorize(daily[:, channels], (6, 5))
                upstream = vectorize(exposure[:, focus])
                descriptors = {
                    "raw": raw,
                    "short": stack_blocks((raw, .77), (meteorology, .23)),
                    "full": stack_blocks((raw, .60), (meteorology, .17), (dynamic, .18), (upstream, .05)),
                    "day": stack_blocks((raw, .51), (meteorology, .14), (dynamic, .13), (day, .22)),
                    "terrain": stack_blocks((raw, .54), (meteorology, .16), (dynamic, .12), (upstream, .18)),
                    "joint": stack_blocks((raw, .60), (meteorology, .17), (dynamic, .18), (upstream, .05)),
                }
                targets = {
                    "focus": torch.cat((low_truth[:, focus], .85 * low_error[:, focus]), 1).flatten(1),
                    "joint": torch.cat((low_truth[:, broad], .85 * low_error[:, broad]), 1).flatten(1),
                }
                reg_target = wide[:, focus, rs, cs].reshape(len(fit), -1)
                fine_target = detail[:, focus, rs, cs].reshape(len(fit), -1)
                grouped = {(fam, dim, fraction) for fam, dim, fraction, *_ in trials.values()}
                score_cache = {}
                for fam, dim, fraction in sorted(grouped):
                    x = descriptors[fam]
                    if fraction:
                        if (fam, dim) not in score_cache:
                            response = targets["joint" if fam == "joint" else "focus"]
                            score_cache[fam, dim] = supervised_scores(x, fit, weights, response, dim, .40)
                        f = fraction * min(1., .50 + len(fit)/4800)
                        x = stack_blocks((x, 1 - f), (score_cache[fam, dim], f))
                    k, kq, lk, lq = kernel_priority(x, fit, query)
                    for name, option in trials.items():
                        if option[:3] != (fam, dim, fraction):
                            continue
                        gate, gate_q = time_gates[option[3]]
                        wf = balancing[name] / balancing[name].mean()
                        matrix = k * (.08 + .92 * gate) + .15 * lk * (.80 + .20 * gate)
                        cross = kq * (.08 + .92 * gate_q) + .15 * lq * (.80 + .20 * gate_q)
                        strength = alpha * option[4]
                        coarse = solve(cross, matrix, wf, .55 * strength) @ reg_target
                        high = solve(cross, matrix, wf, option[5] * strength) @ fine_target
                        m = (coarse + high).reshape(len(query), len(focus), len(py), len(px))
                        result[name][:, focus, rs, cs] += m * SCALE[:, focus] * blend
    for p in result.values():
        p[:, 0].clamp_(0, 100)
    return result


TUNE_TRIALS = {
    'p25_vecindad_a': KernelOption('learn_broad', 0.78, 70, 0.96, 4.1, 0.12, 0.13, 0.72, 0.05),
    'p25_temporal': KernelOption('learn_broad', 0.92, 57, 0.9, 1.6, 0.24, 0.21, 0.76, 0.1),
    'p_viento15': KernelOption('learn_wind', 1.5, 68, 0.94, 3.45, 0.17, 0.17, 0.68),
}


POST_TRIALS = {
    'dinamica_menos_08': ('anomaly', -0.08),
    'tiempo_laplaciano_20': ('time', 0.2),
    'tiempo_detalle_30': ('detail', 0.3),
}


def post_maps(fit, query, base, trials):
    entire = hourly_mean(wrf, fit, period_weight(fit))
    center = entire[hours[query]]
    anomaly = base - center
    prior = date_hour[query]
    pos = torch.argsort(prior)
    sorted_time = prior[pos]

    def adjacent(gap):
        offset = prior + gap
        index = torch.searchsorted(sorted_time, offset.contiguous()).clamp_max(len(prior) - 1)
        row = pos[index]
        valid = prior[row] == offset
        return torch.where(valid[:, None, None, None], anomaly[row], anomaly)

    lagged, ahead = adjacent(-3), adjacent(3)
    laplacian = .5 * (ahead + lagged) - anomaly
    spatial = average_maps(anomaly, 3) - anomaly
    fine = laplacian - average_maps(laplacian, 9)
    time_cycle = center - entire.mean(0, keepdim=True)
    effects = {
        "anomaly": anomaly, "time": laplacian, "lag": .5 * (ahead - lagged),
        "detail": fine, "space": spatial, "cycle": time_cycle,
    }
    out = {}
    for name, (mode, size) in trials.items():
        if mode.startswith("vapour_"):
            effect = size * effects[mode.split("_", 1)[1]]
            corrected = base + effect
            tc, altered = (t.clamp(230, 330) - 273.15 for t in (base[:, 1], corrected[:, 1]))
            ratio = (17.67 * (tc / (tc + 243.5) - altered / (altered + 243.5))).exp()
            corrected[:, 0] = .50 * corrected[:, 0] + .50 * base[:, 0] * ratio
        else:
            corrected = base + size * effects[mode]
        corrected[:, 0].clamp_(0, 100)
        out[name] = corrected
    return out


BIAS_TRIALS_R3 = {
    'sesgo_horario_mapa': (44, 0.52, 17, 0.18, False),
    'sesgo_estable': (55, 0.8, 13, 0.25, True),
}


def bias_round3_maps(query, base, history, trials):
    if not history:
        return {name: base.clone() for name in trials}
    q_eval = date_hour[query]
    forecasts = []
    times = []
    for group, forecast in history:
        valid = date_hour[group] < q_eval.min() - 24
        if valid.any():
            forecasts.append(forecast[valid])
            times.append(group[valid])
    if not times:
        return {name: base.clone() for name in trials}

    rows = torch.cat(times)
    errors = (wrf[rows] - torch.cat(forecasts)) / SCALE
    age = (date_hour[rows].max() - date_hour[rows]).float() / 24
    hod = torch.arange(0, 24, 3)
    r = (hours[rows][None] - hod[:, None]).abs()
    distance = torch.minimum(r, 24 - r)
    result = {}
    for name, (days, shrink, window, mixing, stable) in trials.items():
        w = torch.exp2(-age / days)
        grid_w = ((distance == 0) + mixing * (distance == 3)).float() * w[None]
        grid_w /= grid_w.sum(1, keepdim=True).clamp_min(.01)
        offset = (grid_w @ errors.flatten(1)).reshape(8, 4, 70, 35)
        coarse = (w / w.sum()) @ errors.flatten(1)
        if stable:
            # Achica inversiones de signo entre horas y el sesgo medio del mismo tramo.
            center = coarse.reshape(1, 4, 70, 35) * .65 + offset.mean(0, keepdim=True) * .35
            stability = (offset * center > 0).float() * .55 + .45
            offset = (.60 * offset + .40 * center) * stability
        if window:
            offset = .50 * offset.mean((2, 3), keepdim=True) + .50 * average_maps(offset, window)
        else:
            offset = offset.mean((2, 3), keepdim=True)
        # Evita extrapolar un sesgo grande a una estación con pocos pronósticos previos.
        offset = shrink * offset.clamp(-.24, .24) * min(1., len(rows) / 112)
        prediction = base + offset[hours[query] // 3] * SCALE
        prediction[:, 0].clamp_(0, 100)
        result[name] = prediction
    return result


DELTA_TRIALS = {
    'delta_calor_fisico': ('fisica_36', 'solar_45', 0.48),
    'delta_ajuste_diurno': ('p25_vecindad_a', 'p25_temporal', 0.48),
}


def difference_maps(base, predictions, options):
    forecast = {}
    for name, (first, second, size) in options.items():
        guess = base + size * (predictions[first] - predictions[second])
        guess[:, 0] = guess[:, 0].clip(0, 100)
        forecast[name] = guess
    return forecast


R3_BLEND = (
    {'contextual': 0.12, 'p_viento15': 0.2, 'tiempo_laplaciano_20': 0.4, 'delta_calor_fisico': 0.28},
    {'contextual': -0.41, 'calor_sin_viento': 0.1, 'tiempo_detalle_30': 0.22, 'sesgo_estable': 0.64, 'delta_ajuste_diurno': 0.45},
    {'contextual': -0.75, 'prioridades_12': 0.42, 'dinamica_menos_08': 0.64, 'sesgo_horario_mapa': 0.24, 'delta_calor_fisico': 0.45},
    {'contextual': -0.46, 'persistencia_suave': 0.3, 'dinamica_menos_08': 0.64, 'sesgo_horario_mapa': 0.24, 'delta_calor_fisico': 0.28},
)


def calibration_history(query, cache):
    """Cada bloque usa un contextual ajustado antes de las horas pronosticadas."""
    # DatetimeIndex.take recibe posiciones enteras como un array de NumPy.
    earliest = dates.take(query.cpu().numpy()).min().strftime("%Y%m%d%H")
    forecasts = []
    for label, start, end, alpha in CUTS:
        if end > earliest:
            continue
        if start not in cache:
            limit = (pd.to_datetime(start, format="%Y%m%d%H") - pd.Timedelta(hours=GAP_HOURS)).strftime("%Y%m%d%H")
            fit_rows = torch.from_numpy(np.flatnonzero(train_t < limit))
            mask = (train_t >= start) & (train_t < end) & (hours[:len(train_t)].numpy() % 3 == 0)
            block = torch.from_numpy(np.flatnonzero(mask))
            print(f"Calibración fuera de muestra | {label} | {len(block)} horas", flush=True)
            _, pred = predict_contextual(fit_rows, block, alpha)
            cache[start] = (block, pred)
        forecasts.append(cache[start])
    return forecasts


def refine_round3(fit, query, alpha, base, history=()):
    """Aplica únicamente las ramas elegidas con los cortes de ajuste."""
    result = {"contextual": base}
    result.update(terrain_ridge(fit, query, TERRAIN_TRIALS))
    result.update(priority_maps(fit, query, alpha, PRIORITY_TRIALS))
    result.update(kernel_weather_maps(fit, query, alpha, TUNE_TRIALS))
    result.update(post_maps(fit, query, base, POST_TRIALS))
    result.update(bias_round3_maps(query, base, history, BIAS_TRIALS_R3))
    result.update(difference_maps(base, result, DELTA_TRIALS))
    output = torch.zeros_like(base)
    for index, options in enumerate(R3_BLEND):
        for name, weight in options.items():
            output[:, index] += weight * result[name][:, index]
    output[:, 0].clamp_(0, 100)
    return output


def predict_model(fit, query, alpha, cache):
    _, context = predict_contextual(fit, query, alpha)
    history = calibration_history(query, cache)
    if len(query) and int(query.max()) < len(train_t):
        start = dates.take(query.cpu().numpy()).min().strftime("%Y%m%d%H")
        cache[start] = (query, context)
    return context, refine_round3(fit, query, alpha, context, history)


def read_template(data):
    sample = pd.read_csv(data / "sample_submission.csv", dtype={"id": str})
    if list(sample.columns) != ["id", *COLS] or len(sample) != 646800:
        raise ValueError("La plantilla oficial debe tener las columnas id,RH,T,U,V y 646 800 filas.")
    if not sample["id"].is_unique or not sample["id"].str.fullmatch(r"\d{10}_\d{2}_\d{2}").all():
        raise ValueError("La plantilla contiene IDs repetidos o inválidos.")
    parts = sample["id"].str.split("_", expand=True)
    time_index = pd.Index(test_t).get_indexer(parts[0])
    if (time_index < 0).any():
        raise ValueError("La plantilla contiene horas que faltan en test.npz.")
    row = parts[1].to_numpy(dtype=np.int64)
    col = parts[2].to_numpy(dtype=np.int64)
    needed, inverse = np.unique(time_index, return_inverse=True)
    if (((row < 0) | (row >= 70) | (col < 0) | (col >= 35)).any()
            or not (np.bincount(inverse) == 70 * 35).all()
            or len(needed) != 264
            or (hours[len(train_t) + needed] % 3 != 0).any()):
        raise ValueError("Los IDs deben cubrir exactamente las 264 mallas y horas válidas del test.")
    query = torch.from_numpy(len(train_t) + needed)
    return sample, query, inverse, row, col



from scipy.ndimage import gaussian_filter
from scipy.spatial.distance import cdist
from scipy.linalg import cho_factor, cho_solve
from threadpoolctl import threadpool_limits

REF_NUM = np.array([25.360, 2.0652, 2.6776, 2.0876], dtype=np.float32)


SEED = 71623


class WeatherData:
    """Atributos construidos a partir de GFS, el DEM y las fechas UTC."""

    def __init__(self, folder):
        with np.load(folder / "train.npz", allow_pickle=False) as train:
            self.x = train["X"].astype(np.float32)
            self.y = train["Y"].astype(np.float32).reshape(-1, 2450, 4)
            stamps = train["times"].astype(str)
        with np.load(folder / "test.npz", allow_pickle=False) as test:
            self.x = np.concatenate((self.x, test["X"].astype(np.float32)))
            self.stamps = np.concatenate((stamps, test["times"].astype(str)))
        self.dates = pd.to_datetime(self.stamps, format="%Y%m%d%H")
        self.hours = self.dates.hour.to_numpy()
        self.elapsed = self.dates.to_numpy(dtype="datetime64[h]").astype(np.int64)
        self.offsets = {}
        for off in (-48, -24, -12, -9, -6, -3, -1, 0, 1, 3, 6, 9, 12, 24, 48):
            idx = self.dates.get_indexer(self.dates + pd.Timedelta(hours=off))
            self.offsets[off] = np.where(idx >= 0, idx, np.arange(len(idx)))
        with np.load(folder / "static.npz", allow_pickle=False) as grid_data:
            self.dem = grid_data["dem"].astype(np.float32)
            lat, lon = np.meshgrid(grid_data["wrf_lats"], grid_data["wrf_lons"], indexing="ij")
            glat, glon = grid_data["gfs_lats"], grid_data["gfs_lons"]
        self.lat = lat.ravel()
        self.lon = lon.ravel()
        self.ij = np.stack(((lat - glat[0]) / (glat[-1] - glat[0]) * (len(glat) - 1),
                            (lon - glon[0]) / (glon[-1] - glon[0]) * (len(glon) - 1)))
        self.ij = self.ij.reshape(2, -1).astype(np.float32)
        dy, dx = np.gradient(self.dem / 3000)
        self.terrain = np.column_stack([
            self.lat, self.lon, self.dem.ravel() / 1000, dx.ravel(), dy.ravel(),
            np.hypot(dx, dy).ravel(),
            *[(self.dem - gaussian_filter(self.dem, k)).ravel() / 1000 for k in (1.5, 4, 10)],
            *[np.hypot(*np.gradient(gaussian_filter(self.dem, k) / 3000)).ravel() for k in (2, 6)],
        ]).astype(np.float32)
        rh, temp, u, v = self.x.transpose(3, 0, 1, 2)
        temp_c = temp - 273.15
        gamma = np.log(np.clip(rh / 100, .001, 1.05)) + 17.625 * temp_c / (243.04 + temp_c)
        dewpoint = 243.04 * gamma / (17.625 - gamma)
        pw = 6.1094 * np.exp(gamma)
        divergence = np.gradient(u, axis=2) - np.gradient(v, axis=1)
        curl = np.gradient(v, axis=2) + np.gradient(u, axis=1)
        water_x = np.gradient(pw, axis=2)
        water_y = -np.gradient(pw, axis=1)
        speed = np.hypot(u, v)
        self.ext = np.stack((dewpoint, pw, speed, divergence, curl, u * water_x + v * water_y), axis=-1)
        drift = pd.DatetimeIndex(self.dates).dayofyear.to_numpy()
        solar_declination = .409 * np.sin(2 * np.pi * drift / 365 - 1.39)
        time_angle = (self.hours - 12) * np.pi / 12
        self.calendar = np.column_stack((np.sin(time_angle), np.cos(time_angle),
                                         np.sin(2 * time_angle), np.cos(2 * time_angle),
                                         np.sin(solar_declination), np.cos(solar_declination))).astype(np.float32)

    def samples(self, fields, rows, pix, dy=0., dx=0.):
        i, j = self.ij[:, pix]
        i = np.clip(i + dy, 0, fields.shape[1] - 1)
        j = np.clip(j + dx, 0, fields.shape[2] - 1)
        i0, j0 = i.astype(np.intp), j.astype(np.intp)
        i1, j1 = np.minimum(i0 + 1, fields.shape[1] - 1), np.minimum(j0 + 1, fields.shape[2] - 1)
        wi, wj = (i - i0).astype(np.float32)[:, None], (j - j0).astype(np.float32)[:, None]
        southern = fields[rows, i1, j0] * (1 - wj) + fields[rows, i1, j1] * wj
        northern = fields[rows, i0, j0] * (1 - wj) + fields[rows, i0, j1] * wj
        return northern * (1 - wi) + southern * wi

    def hourly(self, field, fit, weights):
        averages = [np.average(field[fit[self.hours[fit] == h]], axis=0,
                               weights=weights[self.hours[fit] == h]) for h in range(24)]
        return np.stack(averages).astype(np.float32)

    def weights(self, fit, half_life=40, other=.42):
        days = (self.elapsed[fit].max() - self.elapsed[fit]) / 24
        w = np.exp2(-days / half_life) * np.where(self.hours[fit] % 3 == 0, 1., other)
        return (w / w.mean()).astype(np.float32)


def pixel_features(data, rows, pix, climate, g_mean, mode):
    interpolated = data.samples(data.x, rows, pix)
    fine_mean = data.samples(g_mean, data.hours[rows], pix)
    met = data.samples(data.ext, rows, pix)
    old = data.samples(data.x, data.offsets[-6][rows], pix)
    new = data.samples(data.x, data.offsets[6][rows], pix)
    previous = data.samples(data.x, data.offsets[-24][rows], pix)
    next_day = data.samples(data.x, data.offsets[24][rows], pix)
    start = [data.terrain[pix, :6], data.calendar[rows], climate[data.hours[rows], pix] / REF_NUM,
             interpolated, interpolated - fine_mean, met[:, :3], new - old, (new + old) * .5 - interpolated,
             (previous + next_day) * .5 - interpolated]
    if mode == "fisica":
        wind = interpolated[:, 2:4]
        # El viento positivo hacia el norte retrocede hacia índices mayores del GFS.
        upwind = data.samples(data.x, data.offsets[-3][rows], pix,
                              np.clip(wind[:, 1] * .39, -2.3, 2.3), np.clip(-wind[:, 0] * .40, -2.3, 2.3))
        east = data.samples(data.x, rows, pix, dx=1.6)
        west = data.samples(data.x, rows, pix, dx=-1.6)
        south = data.samples(data.x, rows, pix, dy=1.6)
        north = data.samples(data.x, rows, pix, dy=-1.6)
        cross = (east + west + south + north) * .25
        wind_slope = (wind * data.terrain[pix, 3:5]).sum(1)
        local_angle = (data.hours[rows] - 12) * np.pi / 12 + np.deg2rad(data.lon[pix])
        lam = np.deg2rad(data.lat[pix])
        sd, cd = data.calendar[rows, 4:6].T
        zenith = np.sin(lam) * sd + np.cos(lam) * cd * np.cos(local_angle)
        incidence = (zenith + data.terrain[pix, 3] * cd * np.sin(local_angle)
                     + data.terrain[pix, 4] * (np.cos(lam) * sd - np.sin(lam) * cd * np.cos(local_angle)))
        start.extend((data.terrain[pix, 6:], met[:, 3:], interpolated - upwind, east - west,
                      north - south, interpolated - cross, wind_slope[:, None],
                      np.stack((zenith.clip(0, 1), incidence.clip(0, 1)), axis=1)))
    return np.ascontiguousarray(np.concatenate(start, axis=1), dtype=np.float32)


REGRESSION_TRIALS = {
    "lgb_atributos_base": ("base", "recencia", 31, 300),
    "lgb_relieve_adveccion": ("fisica", "recencia", 47, 360),
    "lgb_relieve_balance_temporal": ("fisica", "uniforme", 47, 360),
    "lgb_relieve_balance_regimenes": ("fisica", "regimen", 47, 360),
    "lgb_relieve_ajuste_regularizado": ("fisica", "recencia", 23, 240),
    "lgb_relieve_adaptacion_periodo": ("fisica", "periodo", 47, 360),
}


def hour_weights(data, fit, query, scheme):
    if scheme == "uniforme":
        return data.weights(fit, half_life=640, other=.65)
    w = data.weights(fit)
    speed = data.ext[:, 5:12, 3:10, 2].mean((1, 2))
    humidity = data.x[:, 5:12, 3:10, 0].mean((1, 2))
    if scheme == "regimen":
        keys = 4 * np.searchsorted(np.quantile(speed[fit], (.25, .50, .75)), speed[fit])
        keys += np.searchsorted(np.quantile(humidity[fit], (.25, .50, .75)), humidity[fit])
        counts = np.bincount(keys, minlength=16)
        balance = (counts[keys] / (len(fit) / 16)).clip(.25, 2.5) ** -.45
        w *= balance.astype(np.float32)
    if scheme == "periodo":
        local = np.column_stack((speed, humidity, data.x[:, 5:12, 3:10].mean((1, 2))[:, 1:]))
        local /= local[fit].std(0).clip(.06)
        d = cdist(local[fit], local[query], metric="sqeuclidean")
        density = np.exp(-d / 8).mean(1)
        w *= (density / density.mean()).clip(.28, 2.5).astype(np.float32)
    return w / w.mean()


def boosting_maps(data, fit, query, trials, threads, pixels_per_hour=78, incumbent=None):
    import lightgbm as lgb

    rng = np.random.default_rng(SEED)
    q_rows = np.repeat(query, 2450)
    q_pix = np.tile(np.arange(2450), len(query))
    rows = np.repeat(fit, pixels_per_hour)
    # Cada hora aporta puntos de todas las bandas de altitud con igual probabilidad por celda.
    sorted_pix = np.argsort(data.dem.ravel())
    edges = np.linspace(0, 2450, pixels_per_hour + 1).astype(int)
    pix = sorted_pix[rng.integers(edges[:-1], edges[1:], size=(len(fit), pixels_per_hour)).ravel()]
    climate = data.hourly(data.y, fit, data.weights(fit))
    g_mean = data.hourly(data.x, fit, data.weights(fit))
    if incumbent is not None:
        # Las ramas de detalle aprenden solamente el viento inducido a escala fina.
        anomaly = (data.y[fit] - climate[data.hours[fit]]) / REF_NUM
        sigma = 2.8
        y_fine = anomaly - smooth_fields(anomaly, sigma)
        target = y_fine[np.searchsorted(fit, rows), pix]
        anchor = incumbent.copy()
        baseline_anomaly = incumbent - climate[data.hours[query]]
        anchor[..., 2:] = (climate[data.hours[query]] + smooth_fields(baseline_anomaly, sigma))[..., 2:]
        channels = (2, 3)
    else:
        target = (data.y[rows, pix] - climate[data.hours[rows], pix]) / REF_NUM
        anchor = climate[data.hours[query]].copy()
        channels = range(4)
    outputs = {}
    for mode in {trial[0] for trial in trials.values()}:
        x = pixel_features(data, rows, pix, climate, g_mean, mode)
        xq = pixel_features(data, q_rows, q_pix, climate, g_mean, mode)
        for name, (input_mode, scheme, leaves, trees) in trials.items():
            if input_mode != mode:
                continue
            weights = np.repeat(hour_weights(data, fit, query, scheme), pixels_per_hour)
            predictions = anchor.copy()
            for v in channels:
                settings = dict(objective="regression", learning_rate=.045, num_leaves=leaves,
                                min_data_in_leaf=180, lambda_l2=4., feature_fraction=.82,
                                bagging_fraction=.83, bagging_freq=1, max_bin=95,
                                verbosity=-1, num_threads=threads, seed=SEED, force_col_wise=True)
                estimator = lgb.train(settings, lgb.Dataset(x, label=np.ascontiguousarray(target[:, v]), weight=weights),
                                      num_boost_round=trees)
                if len(fit) == len(data.y):
                    save_booster(f"{name}_{COLS[v]}", estimator)
                estimate = estimator.predict(xq, num_threads=threads).astype(np.float32).reshape(len(query), 2450)
                if incumbent is not None:
                    estimate -= smooth_fields(estimate[..., None], sigma)[..., 0]
                predictions[..., v] += estimate * REF_NUM[v]
            predictions[..., 0].clip(0, 100, out=predictions[..., 0])
            outputs[name] = predictions
            print(f"  {name}", flush=True)
    return outputs


def metric_np(pred, observed):
    rmse = np.sqrt(((pred - observed) ** 2).mean(axis=(0, 1), dtype=np.float64))
    return 1 - (rmse / REF_NUM).mean(), rmse


def smooth_fields(fields, sigma):
    fn = fields.reshape(-1, 70, 35, fields.shape[-1])
    return gaussian_filter(fn, (0, sigma, sigma, 0), mode="nearest").reshape(fields.shape)


def cutoff_rows(data, start):
    origin = np.datetime64(pd.to_datetime(start, format="%Y%m%d%H"), "h").astype(np.int64)
    return np.flatnonzero(data.elapsed[:len(data.y)] < origin - 24)


def fit_climatology(data, fit):
    w = data.weights(fit)
    return data.hourly(data.y, fit, w), data.hourly(data.x, fit, w)


def post_features(data, query, anchor, climate, gf_climate):
    """Separación del campo previsto en anomalía regional y detalle topográfico."""
    delta = (anchor - climate[data.hours[query]]) / REF_NUM
    smooth = smooth_fields(delta, 4.0)
    drift = data.x - gf_climate[data.hours]
    core = drift[:, 5:13, 3:10].mean((1, 2))
    speed = np.hypot(data.x[..., 2], data.x[..., 3])[:, 5:13, 3:10].mean((1, 2))
    synoptic = .25 * (core[data.offsets[-6]] + 2 * core + core[data.offsets[6]])
    tendency = core[data.offsets[6]] - core[data.offsets[-6]]
    region = np.concatenate((synoptic / [9, 1.55, 1.1, 1.1], tendency / [9, 1.55, 1.1, 1.1],
                             (speed[:, None] - 2.5) / 1.4), axis=1)[query].astype(np.float32)
    return (smooth, delta - smooth, region.clip(-4, 4), data.calendar[query, :4])


CALIBRATION_TRIALS = {
    "calibracion_amplitud": ("amplitud", 45, .18, 2., .72),
    "calibracion_amplitud_sin_sesgo": ("escalas", 35, .16, 2., .70),
    "calibracion_meteorologica": ("meteo", 39, .25, 3., .7),
    "calibracion_meteorologica_corta": ("meteo", 18, .32, 4., .7),
    "calibracion_meteorologica_larga": ("meteo", 85, .24, 3., .75),
    "calibracion_meteorologica_fuerte": ("meteo", 45, .115, 3., .85),
    "calibracion_sesgo_por_hora": ("sesgo", 33, .17, 3., .85),
    "calibracion_regimen_diurno": ("fase", 45, .24, 4., .72),
}


def calibration_design(parts, pixel_slice, mode):
    smooth, detail, region, clock_parts = parts
    a = smooth[:, pixel_slice].clip(-3., 3.)
    b = detail[:, pixel_slice].clip(-2., 2.)
    n, p, _ = a.shape
    clock = np.broadcast_to(clock_parts[:, None], (n, p, clock_parts.shape[1]))
    weather = np.broadcast_to(region[:, None], (n, p, region.shape[1]))
    offset = np.ones((n, p, 1), dtype=np.float32)
    if mode == "sesgo":
        inputs = [offset, clock]
    elif mode == "escalas":
        inputs = [a, 2 * b]
    elif mode == "amplitud":
        inputs = [offset, .75 * clock, a, 2 * b]
    elif mode == "meteo":
        inputs = [offset, .75 * clock, a, 2 * b, .55 * weather]
    else:
        inputs = [offset, .75 * clock, a, 2 * b, .55 * weather,
                  .8 * a * clock[:, :, :1], .8 * a * clock[:, :, 1:2]]
    return np.ascontiguousarray(np.concatenate(inputs, axis=2).transpose(1, 0, 2))


def correction_maps(data, fit, query, incumbent, history, trials):
    """Ajusta la corrección con errores de predicciones cronológicas fuera de muestra."""
    if not history:
        return {name: incumbent.copy() for name in trials}
    fitted_parts = []
    fitted_targets = []
    fitted_rows = []
    for previous_start, rows, old in history:
        permitted = data.elapsed[rows] < data.elapsed[query].min() - 24
        if not permitted.any():
            continue
        rows, old = rows[permitted], old[permitted]
        climate, gf_climate = fit_climatology(data, cutoff_rows(data, previous_start))
        fitted_parts.append(post_features(data, rows, old, climate, gf_climate))
        fitted_targets.append((data.y[rows] - old) / REF_NUM)
        fitted_rows.append(rows)
    if not fitted_rows:
        return {name: incumbent.copy() for name in trials}
    climate, gf_climate = fit_climatology(data, fit)
    search_parts = post_features(data, query, incumbent, climate, gf_climate)
    fitted_parts = [np.concatenate(parts) for parts in zip(*fitted_parts)]
    target = np.concatenate(fitted_targets).transpose(1, 0, 2).copy()
    rows = np.concatenate(fitted_rows)
    age = (data.elapsed[rows].max() - data.elapsed[rows]) / 24
    scores = {}
    for name, (mode, days, l2, sigma, gain) in trials.items():
        weights = np.exp2(-age / days).astype(np.float32)
        weights /= weights.sum()
        estimate = None
        for start in range(0, 2450, 175):
            p = slice(start, start + 175)
            x = calibration_design(fitted_parts, p, mode)
            transpose = x.transpose(0, 2, 1) * weights
            dim = x.shape[-1]
            penalty = l2 * np.eye(dim, dtype=np.float32)
            coef = np.linalg.solve(transpose @ x + penalty, transpose @ target[p])
            if estimate is None:
                estimate = np.empty((2450, dim, 4), dtype=np.float32)
            estimate[p] = coef
        coefs = estimate.reshape(70, 35, -1, 4)
        coefs = gaussian_filter(coefs, (sigma, sigma, 0, 0), mode="nearest").reshape(estimate.shape)
        result = incumbent.copy()
        for start in range(0, 2450, 175):
            p = slice(start, start + 175)
            xq = calibration_design(search_parts, p, mode)
            correction = (xq @ coefs[p]).transpose(1, 0, 2).clip(-.27, .27)
            result[:, p] += gain * min(1., len(rows) / 200) * correction * REF_NUM
        result[..., 0].clip(0, 100, out=result[..., 0])
        scores[name] = result
    return scores


ANALOG_ERROR_TRIALS = {
    "error_analogos_regional": ("regimen", .92, 42, 3., .62),
    "error_analogos_detalle": ("regimen", .82, 46, 2., .54),
    "error_analogos_reciente": ("regimen", .93, 19, 4., .56),
    "error_analogos_persistente": ("regimen", 1.35, 76, 3., .66),
    "error_analogos_anomalias": ("anomalia", .73, 50, 3.2, .61),
    "error_analogos_gradientes": ("tendencia", .90, 42, 3., .58),
}


def analog_error_maps(data, fit, query, base, history, trials):
    """Corrige errores históricos de regímenes parecidos con una media regularizada."""
    past = []
    observed = []
    for _, previous_rows, prediction in history:
        permitted = data.elapsed[previous_rows] < data.elapsed[query].min() - 24
        rows = previous_rows[permitted]
        if len(rows):
            past.append(rows)
            observed.append((data.y[rows] - prediction[permitted]) / REF_NUM)
    if not past:
        return {name: base.copy() for name in trials}
    past = np.concatenate(past)
    observed = np.concatenate(observed)
    hours_mul = data.calendar[query, :2] @ data.calendar[past, :2].T
    decay_hour = np.exp(2.6 * (hours_mul - 1))
    w = data.weights(fit)
    ref = data.hourly(data.x, fit, w)
    regional = data.x[:, 5:14:3, 2:11:4].reshape(len(data.x), -1)
    anomaly = (data.x - ref[data.hours])[:, 5:14:3, 2:11:4].reshape(len(data.x), -1)
    ph = data.ext[:, 5:14, 2:11].mean(axis=(1, 2))
    day = lambda z: .5 * z + .25 * (z[data.offsets[-6]] + z[data.offsets[6]])
    change = lambda z: z[data.offsets[9]] - z[data.offsets[-9]]
    descriptors = {"regimen": np.column_stack((day(regional), day(ph))), "anomalia": day(anomaly),
                   "tendencia": np.column_stack((day(anomaly), change(regional), change(ph)))}
    alternatives = {}
    for key, (mode, bandwidth, recency, scale, amplitude) in trials.items():
        x = descriptors[mode]
        standard = x[fit].std(0).clip(.05)
        distance = cdist(x[query] / standard, x[past] / standard, 'sqeuclidean') / x.shape[1]
        age = (data.elapsed[past].max() - data.elapsed[past]) / 24
        relevance = np.exp2(-age / recency)[None] * decay_hour * np.exp(-distance / (2 * bandwidth ** 2))
        normal = relevance.sum(1, keepdims=True)
        neff = normal ** 2 / (relevance ** 2).sum(1, keepdims=True).clip(1.e-10)
        # Se reduce la corrección cuando GFS se aleja de los casos con errores conocidos.
        relevance /= (normal + 7.).clip(1.e-10)
        correction = (relevance.astype(np.float32) @ observed.reshape(len(past), -1)).reshape(base.shape)
        correction = smooth_fields(correction, scale) * (neff / (neff + 12)).astype(np.float32)[:, :, None]
        estimate = base + amplitude * correction.clip(-.32, .32) * REF_NUM
        estimate[..., 0].clip(0., 100., out=estimate[..., 0])
        alternatives[key] = estimate
    return alternatives


def split_scales(base, maps):
    for name in ('lgb_relieve_balance_temporal', 'lgb_relieve_balance_regimenes'):
        if name not in maps:
            continue
        delta = maps[name] - base
        low = smooth_fields(delta, 3.0)
        maps[f'{name}_regional'] = base + low
        maps[f'{name}_detalle'] = base + delta - low
    return maps


def cells(data, rows, mode):
    if mode == 'hora':
        h = data.hours[rows]
        a = h * np.pi / 12
        return np.broadcast_to(np.stack((np.ones_like(a), np.sin(a), np.cos(a)), axis=-1)[:, None, :],
                               (len(rows), 2450, 3)).astype(np.float32)
    elevation = (data.dem.ravel() - 3000) / 2200
    return np.broadcast_to(np.column_stack((np.ones(2450), elevation.clip(-1.3, 1.3)))[None], (len(rows), 2450, 2)).astype(np.float32)


def predict(data, row, base, maps, selection):
    result = base.copy()
    features = None if selection['mode'] == 'global' else cells(data, row, selection['mode'])
    for j, row_weights in enumerate(selection['weights']):
        for name, w in zip(selection['models'], row_weights):
            if not np.any(w):
                continue
            coefficient = w[0] if features is None else (features @ np.asarray(w, dtype=np.float32)).clip(0, .55)
            result[..., j] += coefficient * (maps[name][..., j] - base[..., j])
    result[..., 0].clip(0, 100, out=result[..., 0])
    return result


SELECCION = {
    "mode": "hora",
    "models": [
        "lgb_relieve_balance_temporal_detalle",
        "lgb_relieve_balance_regimenes_detalle",
        "calibracion_meteorologica_larga",
        "calibracion_amplitud",
        "error_analogos_persistente"
    ],
    "weights": [
        [
            [
                0.050752,
                0.000767,
                0.0006565
            ],
            [
                0.050258,
                0.000871,
                0.0011115
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ]
        ],
        [
            [
                0.0400205,
                0.0037245,
                0.01287
            ],
            [
                0.0396825,
                0.003913,
                0.0129935
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ]
        ],
        [
            [
                0.048685,
                0.0076765,
                0.0146055
            ],
            [
                0.043823,
                0.0087295,
                0.015236
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ]
        ],
        [
            [
                0.0478725,
                0.007488,
                0.00988
            ],
            [
                0.030641,
                0.008268,
                0.0112905
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ],
            [
                0.1625,
                0.0,
                0.0
            ]
        ]
    ]
}
NECESITA_HISTORIAL = True
NOMBRE_CSV = 'submission_pucp_ensamble_multiarquitectura.csv'


def nuevo_ensamble(data, fit, query, base, history):
    maps = {}
    with threadpool_limits(limits=HILOS_CPU, user_api="blas"):
        maps.update(boosting_maps(data, fit, query, {key: REGRESSION_TRIALS[key] for key in ['lgb_relieve_balance_regimenes', 'lgb_relieve_balance_temporal']}, HILOS_CPU, pixels_per_hour=48))
        split_scales(base, maps)
        maps.update(correction_maps(data, fit, query, base, history, {key: CALIBRATION_TRIALS[key] for key in ['calibracion_amplitud', 'calibracion_meteorologica_larga']}))
        maps.update(analog_error_maps(data, fit, query, base, history, {key: ANALOG_ERROR_TRIALS[key] for key in ['error_analogos_persistente']}))
        return predict(data, query, base, maps, SELECCION)


def intervalo_nuevo(data, start, end):
    return np.flatnonzero((data.stamps >= start) & (data.stamps < end)
                          & (data.hours % 3 == 0) & (np.arange(len(data.stamps)) < len(data.y)))


def referencia_nueva(fit, wanted, alpha, cache):
    _, previous = predict_model(torch.from_numpy(fit), torch.from_numpy(wanted), alpha, cache)
    return previous.numpy().transpose(0, 2, 3, 1).reshape(len(wanted), 2450, 4)


def emitir_csv(sample, prediction, inverse, row, col, destination):
    values = prediction.reshape(len(prediction), 70, 35, 4)[inverse, row, col]
    if values.shape != (646800, 4) or not np.isfinite(values).all():
        raise ValueError("Las predicciones deben ser finitas y cubrir las 646 800 celdas requeridas.")
    if np.any((values[:, 0] < 0) | (values[:, 0] > 100)):
        raise ValueError("RH debe estar entre 0 y 100.")
    sample[COLS] = values
    destination.parent.mkdir(parents=True, exist_ok=True)
    temp = destination.with_suffix(".csv.tmp")
    sample.to_csv(temp, index=False, float_format="%.4f", lineterminator="\n")
    temp.replace(destination)
    print(f"CSV de Kaggle: {destination.resolve()} | {len(sample):,} filas", flush=True)



from scipy.ndimage import map_coordinates
if importlib.util.find_spec("sklearn") is None:
    subprocess.check_call([sys.executable, "-m", "pip", "install", "--quiet", "scikit-learn"])
from sklearn.utils.extmath import randomized_svd


STARTING_TRIALS = {
    'cero_directo': (28,.11,.52,'directo',.85),
    'cero_directo_global': (49,.17,.67,'directo',1.12),
    'cero_directo_reciente': (12,.15,.62,'directo',.82),
    'cero_vapor': (30,.12,.55,'vapor',.92),
    'cero_vapor_reciente': (14,.15,.56,'vapor',.93),
    'cero_tendencia': (30,.19,.42,'tendencia',.83),
    'cero_terreno': (32,.21,.62,'terreno',.85),
}


def water_pressure(t):
    c = t - 273.15
    return 6.112 * np.exp(17.67*c/(243.5+c))


def project_start(d, rows):
    fields = np.concatenate((d.x[rows], d.ext[rows,:,:,:5]), axis=-1)
    tangent_y = -np.gradient(fields,axis=1)[...,:4]
    tangent_x = np.gradient(fields,axis=2)[...,:4]
    previous = d.x[d.offsets[-1][rows]]
    before = d.x[d.offsets[-24][rows]]
    new = np.concatenate((fields,tangent_x,tangent_y,d.x[rows]-previous,d.x[rows]-before),axis=-1)
    f = new.transpose(0,3,1,2)
    mapper = d.ij.reshape(2,70,35)
    fine = np.stack([[map_coordinates(z,mapper,order=1,mode='nearest') for z in sample] for sample in f])
    local = fine.transpose(2,3,0,1).reshape(2450,len(rows),-1)
    large = fields[:,3:15:3,1:13:3,:5].reshape(len(rows),-1)
    return local,large


def start_maps(d, fit, query, base, trials):
    start_fit = fit[d.hours[fit]==0]
    start_query = query[d.hours[query]==0]
    if len(start_query) == 0:
        return {k:base.copy() for k in trials}
    rows = np.r_[start_fit,start_query]
    n = len(start_fit)
    features, global_fields = project_start(d,rows)
    numerical = d.y[start_fit].copy()
    transformed = {'directo': numerical / REF_NUM}
    vapor = numerical.copy()
    vapor[...,0] = numerical[...,0]*.01*water_pressure(numerical[...,1])
    transformed['vapor'] = vapor / np.array([6.,*REF_NUM[1:]],np.float32)
    age = (d.elapsed[fit[-1]]-d.elapsed[start_fit])/24
    works = {}
    for name,(days,lam,level,mode,width) in trials.items():
        w = np.exp2(-age/days).astype(np.float32)
        w /= w.sum()
        addon = {'vapor':[0,1,2,3,5,6], 'directo':list(range(4)),
                 'terreno':[*range(4),*range(9,17)], 'tendencia':[*range(4),*range(17,25)]}[mode]
        x = features[:,:,addon]
        xf = x[:,:n]
        xm = (xf*w[None,:,None]).sum(1,keepdims=True)
        sd = np.sqrt(((xf-xm)**2 * w[None,:,None]).sum(1,keepdims=True)).clip(.06)
        z = ((x-xm)/sd).clip(-5,5)
        zf = z[:,:n]
        left = zf.transpose(0,2,1) * w
        yy = transformed['vapor' if mode=='vapor' else 'directo'].transpose(1,0,2)
        ymean = (yy*w[None,:,None]).sum(1,keepdims=True)
        sol = np.linalg.solve(left@zf + lam*np.eye(x.shape[2],dtype=np.float32),left@(yy-ymean))
        estimate = (ymean + z@sol).transpose(1,0,2)
        gmean = (global_fields[:n]*w[:,None]).sum(0)
        gsd = np.sqrt(((global_fields[:n]-gmean)**2*w[:,None]).sum(0)).clip(.08)
        g = (global_fields-gmean)/gsd / np.sqrt(global_fields.shape[1])
        inner = g@g[:n].T
        norm = np.square(g).sum(1)
        distances = (norm[:,None]+norm[None,:n]-2*inner).clip(0)
        kernels = .72*np.exp(-distances/(2*width**2)) + .28/(1+distances/8) + .12*inner
        K = kernels[:n].copy()
        K.flat[::n+1] += level/(w*n)
        err = yy.transpose(1,0,2)-estimate[:n]
        map_residual = cho_solve(cho_factor(K,check_finite=False),kernels[n:].T.copy(),check_finite=False).T @ err.reshape(n,-1)
        pred = estimate[n:]+map_residual.reshape(len(start_query),2450,4)
        if mode=='vapor':
            pred[...,1:] *= REF_NUM[1:]
            pred[...,0] = 600 * pred[...,0] / water_pressure(pred[...,1])
        else:
            pred *= REF_NUM
        result = base.copy()
        pred[...,0].clip(0.,100.,out=pred[...,0])
        result[d.hours[query]==0] = pred
        works[name] = result
    return works

def midnight_specialist(data, fit, query, base):
    conf = {k:STARTING_TRIALS[k] for k in ('cero_directo','cero_vapor')}
    by_mode = start_maps(data,fit,query,base,conf)
    return .55*by_mode['cero_directo']+.45*by_mode['cero_vapor']


def fuse(data, rows, anchor, predictions, rule):
    result = anchor.copy()
    later = data.hours[rows] > 0
    for name,beta in rule.items():
        delta = predictions[name][later] - anchor[later]
        result[later] += delta * np.asarray(beta,dtype=np.float32)
    return dclip(result)

STATE_TRIALS = {
    'estado_12_suave': (12,.35,.20,.22,36,'dia'),
    'estado_12_fuerte': (12,1.45,.20,.22,36,'dia'),
    'estado_20_suave': (20,.38,.22,.19,41,'dia'),
    'estado_20_medio': (20,.88,.22,.19,41,'dia'),
    'estado_20_fuerte': (20,2.05,.22,.19,41,'dia'),
    'estado_20_regional': (20,.83,.30,.25,41,'actual'),
    'estado_20_reciente': (20,.84,.27,.21,18,'dia'),
    'estado_32_medio': (32,.90,.23,.24,38,'dia'),
    'estado_32_suave': (32,.32,.23,.24,38,'dia'),
    'estado_32_fuerte': (32,1.85,.19,.16,38,'dia'),
}


def sparse_basis(d, fit, rank):
    w = d.weights(fit,45,.67)
    climate = d.hourly(d.y,fit,w) / REF_NUM
    anomaly = d.y[fit] / REF_NUM - climate[d.hours[fit]]
    bases = []
    for j in range(4):
        _, _, vectors = randomized_svd(anomaly[:,:,j] * w[:,None]**.5,
                                       n_components=rank, n_iter=4,random_state=711+j)
        bases.append(vectors.T)
    return climate, anomaly, np.stack(bases)


def state_input(d, rows, fit, weight, regime):
    pred = d.x[:,2:15:3,1:12:3].reshape(len(d.x),-1)
    physics = d.ext[:,4:14:4,2:11:3].reshape(len(d.x),-1)
    x = np.concatenate((pred,.8*physics),1)
    hourly = d.hourly(x,fit,weight)
    z = x - hourly[d.hours]
    s = np.sqrt(np.average(z[fit]**2,axis=0,weights=weight)).clip(.07)
    z /= s
    hs = d.hours[rows]
    day0 = d.elapsed[rows]-hs
    pts = day0[:, None]+np.array([0,3,6,9,12,15,18,21,23])
    idx = np.searchsorted(d.elapsed,pts).clip(0,len(d.elapsed)-1)
    idx = np.where(d.elapsed[idx]==pts,idx,rows[:,None])
    zz = z[rows]
    past, future = z[d.offsets[-3][rows]],z[d.offsets[3][rows]]
    blocks = [zz,.60*(future-past)]
    if regime == 'dia':
        blocks.extend([.57*z[idx[:,0]],.55*z[idx].mean(1),.45*(z[idx[:,6]]-z[idx[:,3]])])
    u = np.concatenate(blocks,1).clip(-6,6)
    fit_u = u[:len(fit)]
    mean = np.average(fit_u,axis=0,weights=weight)
    _, sv, rot = randomized_svd((fit_u-mean)*weight[:,None]**.5,n_components=27,n_iter=3,random_state=6)
    return np.ascontiguousarray((u-mean) @ rot.T / (sv/len(fit)**.5).clip(.35)**.65, dtype=np.float32)


def transitions(d, fit, query, y, drivers, weight, regularization, persistence):
    n = len(fit)
    row = np.r_[fit,query]
    h = d.hours[row]
    earlier = d.offsets[-3][fit]
    earlier_row = np.searchsorted(fit,earlier).clip(0,n-1)
    identifies = (fit[earlier_row] == earlier) & (h[:n] >= 3) & (earlier != fit)
    size = y.shape[1]
    neutral = (1-persistence)*np.eye(size,dtype=np.float32)
    edge = y[earlier_row]
    # Hora en el ciclo del pronóstico como parámetro de cada transición.
    centers = np.array([3.,6.,9.,12.,15.,18.,21.])
    driver = np.concatenate((np.ones((len(row),1),dtype=np.float32), drivers),1)
    design = np.concatenate((edge, driver[:n]),1)
    target = y - edge @ neutral
    res = {}
    base_penalty = np.ones(design.shape[1],dtype=np.float32)*regularization
    base_penalty[size] = .04
    base_penalty[size+1:] *= 1.45
    for center in centers:
        local = (np.exp(-abs(h[:n]-center)**2/(2*2.4**2)) * weight * identifies).astype(np.float32)
        local /= max(local.sum(), 1.e-6)
        xt = design.T*local
        coef = np.linalg.solve(xt @ design + np.diag(base_penalty), xt @ target)
        a = (neutral+coef[:size]).T
        cov = np.average((design @ coef-target)**2,axis=0,weights=local)
        res[int(center)] = (a, driver[n:] @ coef[size:], (cov+.12)**-.58)
    return res


def consistent_sequence(d, query, latent, dynamic, intensity, initial_precision=1.):
    size = latent.shape[1]
    stamped = d.elapsed[query]
    forecast = latent.copy()
    for day in np.unique(stamped//24):
        where = np.flatnonzero(stamped//24==day)
        n = len(where)
        design = np.eye(n*size,dtype=np.float32)
        rhs = latent[where].flatten().copy()
        if d.hours[query[where[0]]] == 0:
            design[:size,:size] *= initial_precision
            rhs[:size] *= initial_precision
        changed = False
        for j in range(1,n):
            current, last = where[j],where[j-1]
            if stamped[current]-stamped[last] != 3:
                continue
            changed = True
            left, right = slice((j-1)*size,j*size), slice(j*size,(j+1)*size)
            a, b, factor = dynamic[d.hours[query[current]]]
            wt = (factor*intensity).astype(np.float32)
            diag_a = a.T * wt
            design[left,left] += diag_a @ a
            design[right,right].flat[::size+1] += wt
            design[left,right] -= diag_a
            design[right,left] -= diag_a.T
            rhs[left] -= diag_a @ b[current]
            rhs[right] += wt*b[current]
        if changed:
            forecast[where] = cho_solve(cho_factor(design,check_finite=False,overwrite_a=True),rhs,
                                         check_finite=False).reshape(n,size)
    return forecast


def state_maps(d, fit, query, baseline, configs, initial_precision=1.):
    max_rank = max(opt[0] for opt in configs.values())
    climate, anomaly, all_bases = sparse_basis(d,fit,max_rank)
    source = baseline / REF_NUM - climate[d.hours[query]]
    out = {}
    cached = {}
    for name,(rank,intensity,regularization,persistence,half_life,regime) in configs.items():
        key = (rank,regularization,persistence,half_life,regime)
        if key not in cached:
            basis = all_bases[:,:,:rank]
            w = d.weights(fit,half_life,.68)
            y = np.einsum('npv,vpr->nvr',anomaly,basis)
            std = np.sqrt(np.average(y**2,axis=0,weights=w)).clip(.25)
            y = (y/std).reshape(len(fit),-1)
            baseline_state = (np.einsum('npv,vpr->nvr',source,basis)/std).reshape(len(query),-1)
            drivers = state_input(d,np.r_[fit,query],fit,w,regime)
            dynamics = transitions(d,fit,query,y,drivers,w,regularization,persistence)
            cached[key] = (basis, std, baseline_state, dynamics)
        basis, std, z, dynamics = cached[key]
        corrected = consistent_sequence(d,query,z,dynamics,intensity,initial_precision)
        delta = (corrected-z).reshape(len(query),4,rank)*std
        p = baseline + np.einsum('nvr,vpr->npv',delta,basis)*REF_NUM
        p[...,0].clip(0,100,out=p[...,0])
        out[name] = p
    return out

def state_branches(data, fit, query, initial, branches):
    settings = {name:STATE_TRIALS[name] for name in branches}
    if not settings:
        return {}
    return state_maps(data,fit,query,initial,settings,initial_precision=8.)

class BlockLead(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.local = nn.Conv2d(width, width, 3, padding=1)
        self.norm = nn.GroupNorm(4, width)
        self.cross = nn.Conv2d(width, width, 3, padding=1)
        self.phase = nn.Linear(8, width)

    def forward(self, x, clock):
        f = self.norm(self.local(x)) + self.phase(clock)[:, :, None, None]
        return x + .45 * self.cross(F.silu(f))


class CycleWRF(nn.Module):
    def __init__(self, channels, width, geometry, rank):
        super().__init__()
        self.register_buffer('geometry', geometry)
        self.init = nn.Conv2d(channels, width, 1)
        self.blocks = nn.ModuleList(BlockLead(width) for _ in range(2))
        self.coarse = nn.Sequential(nn.Conv2d(width+3, width, 3, padding=1), nn.SiLU(),
                                    nn.Conv2d(width, 4, 1))
        self.fine = nn.Sequential(nn.Linear(4*width+8, 2*width), nn.SiLU(),
                                  nn.Dropout(.12), nn.Linear(2*width, 4*rank))
        nn.init.normal_(self.coarse[-1].weight, std=.01)
        nn.init.zeros_(self.coarse[-1].bias)
        nn.init.normal_(self.fine[-1].weight, std=.01)
        nn.init.zeros_(self.fine[-1].bias)

    def forward(self, x, clock, topo):
        h = F.silu(self.init(x))
        for block in self.blocks:
            h = block(h, clock)
        patch = F.grid_sample(h, self.geometry.expand(len(h), -1, -1, -1), align_corners=True, padding_mode='border')
        fine_basis = self.fine(torch.cat((F.adaptive_avg_pool2d(patch, 2).flatten(1), clock), dim=1)).reshape(len(h), 4, -1)
        coarse = self.coarse(torch.cat((patch, topo.expand(len(h), -1, -1, -1)), dim=1))
        return coarse, fine_basis


def cycle_features(d, fit, query, mode, weight):
    rows = np.r_[fit, query]
    age = d.hours[rows]
    elapsed_day = d.elapsed[rows]-age
    points = elapsed_day[:, None] + np.array([0,3,6,9,12,15,18,21,23])
    found = np.searchsorted(d.elapsed, points).clip(0,len(d.elapsed)-1)
    present = d.elapsed[found] == points
    ids = np.where(present, found, rows[:,None])
    state = d.x[rows]
    theta = d.x[ids[:,0]]
    before = d.x[d.offsets[-3][rows]]
    after = d.x[d.offsets[3][rows]]
    daily = d.x[ids]
    features = [state, d.ext[rows], after-before]
    if mode != 'solo_hora':
        features.extend([theta, state-theta, daily.mean(1),
                         daily[:,5:8].mean(1)-daily[:,1:4].mean(1),
                         daily[:,7]-daily[:,4]])
    z = np.concatenate(features, axis=-1)
    x_m = np.stack([np.average(z[:len(fit)][age[:len(fit)] == j], axis=0,
                               weights=weight[age[:len(fit)] == j]) for j in range(24)])
    centered = z - x_m[age]
    scale = np.sqrt(np.average(centered[:len(fit)]**2, axis=0, weights=weight)).clip(.11)
    raw_mean = np.average(z[:len(fit)],axis=0,weights=weight)
    raw_scale = np.sqrt(np.average((z[:len(fit)]-raw_mean)**2,axis=0,weights=weight)).clip(.12)
    x = np.concatenate((centered/scale, (z-raw_mean)/raw_scale),axis=-1).clip(-6,6)
    a = age/23
    clock = np.column_stack((d.calendar[rows,:4], a, np.exp(-age/3), present.mean(1), np.maximum(0,np.cos((age-17.1)*np.pi/12))))
    return torch.tensor(x.transpose(0,3,1,2), dtype=torch.float32), torch.tensor(clock, dtype=torch.float32)


def cycle_maps(d, fit, query, variants, threads=4):
    torch.set_num_threads(threads)
    torch.set_float32_matmul_precision('highest')
    ij = torch.tensor(d.ij.reshape(2,70,35))
    xy = torch.stack((ij[1]/6 - 1,ij[0]/8 - 1))[None]
    grid = F.avg_pool2d(xy,5).permute(0,2,3,1)
    dem = torch.from_numpy(d.dem).reshape(1,1,70,35)/4000.
    t = torch.cat((dem, xy),1)
    topo = F.avg_pool2d(t,5)
    n = len(fit)
    output = {}
    for name, (mode, strength, seed, days, checkpoints) in variants.items():
        torch.manual_seed(seed)
        response, intercept, w = constructed_target(d, fit, query, days, strength)
        x, clock = cycle_features(d, fit, query, mode, w)
        targets = torch.from_numpy(response.reshape(n,70,35,4).transpose(0,3,1,2).copy())
        w = torch.from_numpy(w)
        low = F.avg_pool2d(targets, 5)
        high = targets - F.interpolate(low, scale_factor=5, mode='bilinear',align_corners=False)
        rank = 18
        fine_maps, coefficients = [], []
        for v in range(4):
            _, _, vt = torch.pca_lowrank(high[:, v].flatten(1) * w.sqrt()[:,None],q=rank+5,niter=2,center=False)
            basis = vt[:, :rank].contiguous()
            fine_maps.append(basis)
            coefficients.append(high[:,v].flatten(1) @ basis)
        del high, targets
        pca = torch.stack(fine_maps)
        coeff = torch.stack(coefficients, 1)
        low_sd = (low.square().mean((0,2,3))).sqrt().clamp_min(.24)[None,:,None,None]
        pc_sd = coeff.square().mean(0).sqrt().clamp_min(.3)
        nn_model = CycleWRF(x.shape[1], 32, grid, rank)
        opt = torch.optim.AdamW(nn_model.parameters(), lr=.0018, weight_decay=.034)
        anneal = torch.optim.lr_scheduler.CosineAnnealingLR(opt,T_max=max(checkpoints),eta_min=.00019)
        for ep in range(1,max(checkpoints)+1):
            nn_model.train()
            for index in torch.randperm(n).split(64):
                a, c = x[index], clock[index]
                blend = .16 * torch.rand(len(index),1,1,1)
                xb = a.lerp(a.flip((0,)),blend) + torch.randn(1,x.shape[1],1,1)*.022
                cb = c.lerp(c.flip((0,)),blend[:,:,0,0])
                y1 = (low[index]/low_sd).lerp((low[index]/low_sd).flip((0,)),blend)
                y2 = (coeff[index]/pc_sd).lerp((coeff[index]/pc_sd).flip((0,)),blend[:,:,:,0])
                p, s = nn_model(xb, cb, topo)
                field = ((p-y1).square() * low_sd.square()).mean((1,2,3))
                detail = ((s-y2).square() * pc_sd.square()).mean((1,2)) * rank / 2450
                loss = ((field + detail * 4.) * w[index]).mean()
                opt.zero_grad(set_to_none=True)
                loss.backward()
                nn.utils.clip_grad_norm_(nn_model.parameters(), 2.)
                opt.step()
            anneal.step()
            if ep in checkpoints:
                nn_model.eval()
                if len(fit) == len(d.y) and ep == max(checkpoints):
                    save_neural("ciclo_diario", nn_model)
                with torch.inference_mode():
                    p, s = nn_model(x[n:], clock[n:], topo)
                    coarse = F.interpolate(p*low_sd,scale_factor=5,mode='bilinear',align_corners=False)
                    fine = torch.einsum('nvr,vpr->nvp',s*pc_sd,pca).reshape_as(coarse)
                    pred = (coarse + fine).numpy().transpose(0,2,3,1).reshape(len(query),2450,4)
                output[f'{name}_{ep}'] = dclip((intercept+pred)*REF_NUM)
        print(name, 'modelo entrenado', flush=True)
    return output


NEURAL_TRIALS = {
    'ciclo_estado_evolucion': ('trayectoria',.65,6731,36,(8,16,24)),
    'ciclo_completo_directo': ('trayectoria',0.,6731,36,(8,16,24)),
    'ciclo_control_solo_hora': ('solo_hora',0.,6731,36,(8,16,24)),
}

def hourly_baseline(d, fit, rows, w):
    return d.hourly(d.y, fit, w)[d.hours[rows]] / REF_NUM


def fingerprints(d, rows, sector):
    """Campos GFS presentes, iniciales y trayectoria futura ya disponible en el paquete."""
    # Cada columna de un día queda anclada en la misma hora UTC 00.
    midnight = d.elapsed[rows] - d.hours[rows]
    daily_times = midnight[:, None] + np.array([0, 3, 6, 9, 12, 15, 18, 21, 23])
    positions = np.searchsorted(d.elapsed, daily_times).clip(0, len(d.elapsed)-1)
    available = d.elapsed[positions] == daily_times
    positions = np.where(available, positions, rows[:, None])
    iy, ix = sector
    local = d.x[:, iy:iy+7:2, ix:ix+7:2].reshape(len(d.x), -1)
    p = d.ext[:, iy:iy+7:3, ix:ix+7:3, :5].reshape(len(d.x), -1)
    region = d.x[:, 2:15:4, 1:12:3].reshape(len(d.x), -1)
    seq = local[positions]
    hour0 = local[positions[:, 0]]
    past0 = np.searchsorted(d.elapsed, midnight - 1).clip(0, len(d.elapsed)-1)
    previous = np.where(d.elapsed[past0] == midnight-1, past0, positions[:, 0])
    align = np.expand_dims(np.minimum(d.hours[rows] / 9, 1), axis=1)
    h = rows
    l3, f3 = d.offsets[-3][h], d.offsets[3][h]
    return {
        'actual': [local[h], p[h], region[h]],
        'inicio': [hour0, p[positions[:, 0]], region[positions[:, 0]],
                   hour0 - local[previous]],
        'evolucion': [local[h] - hour0, (local[f3] - local[l3]) * align,
                      seq[:, 4:7].mean(1) - seq[:, 1:4].mean(1)],
        'dia': [seq.mean(1), seq[:, 7] - seq[:, 2],
                seq[:, 6] - (seq[:, 3] + seq[:, 8])*.5],
    }, positions[:,0], available[:,0]


def normalized_distance(blocks, fit_size, hours, weight, by_hour):
    pieces = []
    for X in blocks:
        if by_hour:
            climatology = np.stack([np.average(X[:fit_size][hours[:fit_size] == h], axis=0,
                                               weights=weight[hours[:fit_size] == h])
                                    for h in range(24)])
            x = X - climatology[hours]
        else:
            x = X - np.average(X[:fit_size], axis=0, weights=weight)
        sd = np.sqrt(np.average(x[:fit_size]**2, axis=0, weights=weight)).clip(.09)
        pieces.append(np.asarray((x / sd).clip(-6, 6) / np.sqrt(X.shape[1]), dtype=np.float32))
    v = np.concatenate(pieces, axis=1) / np.sqrt(len(pieces))
    a = v[:fit_size]
    aa = a @ a.T
    ab = v[fit_size:] @ a.T
    an, bn = aa.diagonal(), np.square(v[fit_size:]).sum(1)
    return [(an[:,None] + an[None] - 2*aa).clip(0), (bn[:,None] + an[None] - 2*ab).clip(0)], [aa, ab]


def base_regression(d, fit, query, w, raw):
    """Predice el estado inicial independientemente de la evolución horaria."""
    rows = np.r_[fit, query]
    hour0 = rows[d.hours[rows] == 0]
    # Usa coordenadas de todos los puntos WRF a la vez y términos locales de temperatura y viento.
    gfs_start = d.x[hour0].transpose(0, 3, 1, 2)
    geom = d.ij.reshape(2, 70, 35)
    proj = np.stack([[map_coordinates(m, geom, order=1, mode='nearest') for m in day] for day in gfs_start])
    ns = (hour0 < fit[-1]+1).sum()
    ref = d.y[hour0[:ns]] / REF_NUM
    age = (d.elapsed[hour0[ns-1]] - d.elapsed[hour0[:ns]]) / 24
    sw = np.exp2(-age/34).astype(np.float32)
    sw /= sw.sum()
    xp = proj.transpose(2,3,0,1).reshape(2450,len(hour0),4)
    xf = xp[:, :ns]
    xmean = (xf * sw[None,:,None]).sum(1,keepdims=True)
    scale = np.sqrt(((xf-xmean)**2 * sw[None,:,None]).sum(1,keepdims=True)).clip(.10)
    x = ((xp - xmean) / scale).clip(-5,5)
    f = x[:, :ns]
    yt = ref.transpose(1,0,2)
    ymean = (yt * sw[None,:,None]).sum(1,keepdims=True)
    XtW = f.transpose(0,2,1) * sw
    coef = np.linalg.solve(XtW @ f + .075 * np.eye(4,dtype=np.float32), XtW @ (yt - ymean))
    anchor = (ymean + x @ coef).transpose(1,0,2)
    # El kernel regional corrige el residual de la inicialización en toda la malla.
    fingerprint, _, _ = fingerprints(d, hour0, (7,3))
    dists, dots = normalized_distance(fingerprint['inicio'][:3], ns,
                                      d.hours[hour0], sw, False)
    k, kv = [(.67*np.exp(-z/2.9)+.33*np.exp(-z/11)+.13*p) for z,p in zip(dists,dots)]
    k.flat[::ns+1] += .55 / (sw*ns)
    if len(hour0)>ns:
        aa = cho_solve(cho_factor(k,check_finite=False), kv.T.copy(),check_finite=False).T
        anchor[ns:] += (aa @ (ref - anchor[:ns]).reshape(ns,-1)).reshape(-1,2450,4)
    return hour0, anchor


def constructed_target(d, fit, query, age_decay, init_strength):
    weight = d.weights(fit, age_decay, .72)
    rows = np.r_[fit, query]
    climate = hourly_baseline(d, fit, rows, weight)
    if init_strength == 0:
        return d.y[fit]/REF_NUM-climate[:len(fit)], climate[len(fit):], weight
    # Incluye cualquier 00 UTC disponible aunque no sea una hora que pide la plantilla.
    q_expand = np.union1d(query, np.flatnonzero((d.hours == 0) & (d.elapsed >= d.elapsed[query].min()-23)
                                               & (d.elapsed <= d.elapsed[query].max())))
    q_expand = q_expand[q_expand > fit[-1]]
    hour0, estimate0 = base_regression(d, fit, q_expand, weight, None)
    position0 = np.searchsorted(d.elapsed[hour0], d.elapsed[rows]-d.hours[rows])
    position0 = np.minimum(position0, len(hour0)-1)
    known0 = (d.elapsed[hour0[position0]] == d.elapsed[rows]-d.hours[rows])
    climate0 = d.hourly(d.y, fit, weight)[0] / REF_NUM
    y0 = estimate0[position0].copy()
    f0 = hour0[position0[:len(fit)]]
    mask = known0[:len(fit)] & (f0 <= fit[-1])
    y0[np.flatnonzero(mask)] = d.y[f0[mask]] / REF_NUM
    # El efecto de la condición inicial decae y su magnitud se prueba como hipótesis.
    remaining = init_strength * np.exp(-d.hours[rows] / 28.)
    delta = (y0-climate0) * (remaining*known0).astype(np.float32)[:,None,None]
    base = climate + delta
    return d.y[fit]/REF_NUM-base[:len(fit)], base[len(fit):], weight


def dclip(prediction):
    prediction[...,0].clip(0,100,out=prediction[...,0])
    return prediction

MEZCLA_CICLO = {
    "ciclo_estado_evolucion_24": [
        0.264094,
        0.053412,
        0.078647,
        0.156577
    ],
    "estado_20_suave": [
        0.141031,
        0.02119,
        0.089401,
        0.090765
    ]
}

CSV_NUEVO_CICLO = 'submission_pucp_ciclo_diario.csv'

def predecir_ramas_del_ciclo(data, fit, query, initial):
    branches = {}
    branches.update(state_branches(data, fit, query, initial, ['estado_20_suave']))
    branches.update(cycle_maps(data, fit, query, {"ciclo_estado_evolucion": NEURAL_TRIALS["ciclo_estado_evolucion"]}, HILOS_CPU))
    return branches

# Ejecución de la variante de ciclo diario.
def predictor_del_ciclo(data, fit, query, base):
    with threadpool_limits(limits=HILOS_CPU, user_api="blas"):
        initial = midnight_specialist(data, fit, query, base)
        branches = predecir_ramas_del_ciclo(data, fit, query, initial)
        return fuse(data, query, initial, branches, MEZCLA_CICLO)


def referencia_desde_csv(path, sample, inverse, row, col, count):
    prior = pd.read_csv(path, dtype={"id": str})
    if list(prior) != ["id", *COLS] or not prior["id"].equals(sample["id"]):
        raise ValueError("El CSV de referencia debe tener los mismos IDs y columnas que sample_submission.csv.")
    values = prior[COLS].to_numpy(dtype=np.float32)
    if not np.isfinite(values).all() or np.any((values[:, 0] < 0) | (values[:, 0] > 100)):
        raise ValueError("El CSV de referencia contiene valores fuera de las unidades esperadas.")
    maps = np.empty((count, 70, 35, 4), dtype=np.float32)
    maps[inverse, row, col] = values
    return maps.reshape(count, 2450, 4)


def ejecutar_ciclo():
    tic = perf_counter()
    data_folder = find_data(Path(CARPETA_DATOS) if CARPETA_DATOS else None)
    configure(data_folder, HILOS_CPU)
    data = WeatherData(data_folder)
    sample, needed, inverse, row, col = read_template(data_folder)
    query = needed.numpy()
    fit = np.arange(len(data.y), dtype=np.int64)
    base_csv = Path(CSV_BASE_049704) if CSV_BASE_049704 else data_folder / NOMBRE_CSV
    base_exists = base_csv.is_file()
    if CSV_BASE_049704 and not base_exists:
        raise FileNotFoundError(base_csv)
    history = []
    contextual_cache = {}
    if VALIDAR_CORTES or not base_exists:
        for label, start, end, alpha in CUTS:
            historic_fit = cutoff_rows(data, start)
            historic_query = intervalo_nuevo(data, start, end)
            print(f"Historial | {label} | {len(historic_fit)} horas de ajuste", flush=True)
            physical = referencia_nueva(historic_fit, historic_query, alpha, contextual_cache)
            if VALIDAR_CORTES:
                prior = nuevo_ensamble(data, historic_fit, historic_query, physical, history)
                changed = predictor_del_ciclo(data, historic_fit, historic_query, prior)
                y = data.y[historic_query]
                score_prior, _ = metric_np(prior, y)
                score_final, rmse = metric_np(changed, y)
                print(f"{label}: {score_prior:.6f} a {score_final:.6f} | RMSE {np.round(rmse, 5)}", flush=True)
            history.append((start, historic_query, physical))
    if base_exists:
        print(f"Referencia cargada: {base_csv.name}", flush=True)
        prior = referencia_desde_csv(base_csv, sample, inverse, row, col, len(query))
    else:
        print("Entrenando el ensamble de referencia con los archivos oficiales", flush=True)
        physical = referencia_nueva(fit, query, 1.60, contextual_cache)
        prior = nuevo_ensamble(data, fit, query, physical, history)
    print(f"Ciclo diario | {len(fit)} horas oficiales de ajuste | {len(query)} horas de prueba", flush=True)
    pred = predictor_del_ciclo(data, fit, query, prior)
    destination = Path(CARPETA_SALIDA) / CSV_NUEVO_CICLO
    emitir_csv(sample, pred, inverse, row, col, destination)
    print(f"Tiempo total: {(perf_counter() - tic) / 60:.1f} min", flush=True)
    return destination





def split_scale(x,sigma=3.):
    return gaussian_filter(x.reshape(-1,70,35,x.shape[-1]),(0,sigma,sigma,0),mode='reflect').reshape(x.shape)


def exposed_delta(d,query,base,map_candidate,band):
    z = map_candidate-base
    z[d.hours[query]==0] = 0.
    if band=='baja':
        return split_scale(z)
    if band=='alta':
        return z-split_scale(z)
    return z

def start_and_phase_maps(d,q,base,maps,start_weights,rule):
    forecast=base.copy()
    early=d.hours[q]==0
    for key,w in start_weights.items():
        forecast[early] += w*(maps[key][early]-base[early])
    for term in rule:
        where=np.isin(d.hours[q],term['hours'])
        delta=exposed_delta(d,q,base,maps[term['name']],term['band'])
        v=term['variable']
        forecast[where,:,v] += term['weight']*delta[where,:,v]
    forecast[...,0].clip(0,100,out=forecast[...,0])
    return forecast

PRIOR_INITIAL_TRIALS = {
    'inicio_identidad_bilineal': (1,36.,.16,.83,'simple'),
    'inicio_identidad_bicubica': (3,36.,.16,.83,'simple'),
    'inicio_identidad_reciente': (3,19.,.21,.87,'simple'),
    'inicio_vapor_bicubico': (3,38.,.19,.91,'vapor'),
    'inicio_vapor_bilineal': (1,40.,.17,.88,'vapor'),
    'inicio_gradientes_bicubicos': (3,38.,.30,.93,'gradientes'),
    'inicio_residual_local': (3,35.,.22,2.5,'simple'),
}


def local_cold_fields(d,q,order,extra=False):
    g = d.x[q]
    if extra:
        dx=np.gradient(g,axis=2)
        dy=-np.gradient(g,axis=1)
        fields=np.concatenate((g,dx,dy), axis=-1)
    else:
        fields=g
    spatial=d.ij.reshape(2,70,35)
    return np.stack([[map_coordinates(channel,spatial,order=order,mode='nearest') for channel in frame.transpose(2,0,1)] for frame in fields]).transpose(2,3,0,1).reshape(2450,len(q),-1)


def identity_cold_maps(d,fit,query,base,options):
    valid = d.hours[query]==0
    if not np.any(valid):
        return {name:base.copy() for name in options}
    training=fit[d.hours[fit]==0]
    rows=np.r_[training,query[valid]]
    n=len(training)
    age=(d.elapsed[fit[-1]]-d.elapsed[training])/24
    observed=d.y[training].transpose(1,0,2).copy()
    features={k:local_cold_fields(d,rows,k,True) for k in {a[0] for a in options.values()}}
    regional=d.x[rows,3:15:3,1:13:3].reshape(len(rows),-1)
    out={}
    for key,(order,life,l2,alpha,mode) in options.items():
        local=features[order]
        inp=local if mode=='gradientes' else local[:,:,:4]
        coords=local[:,:,:4].copy()
        truth=observed.copy()
        divisor=REF_NUM.copy()
        if mode=='vapor':
            coords[:,:,0]=coords[:,:,0]*.01*water_pressure(coords[:,:,1])
            truth[:,:,0]=truth[:,:,0]*.01*water_pressure(truth[:,:,1])
            divisor[0]=5.5
            inp=np.concatenate((inp,coords[:,:,:1]),axis=2)
        actual=(truth-coords[:,:n])/divisor
        wt=np.exp2(-age/life).astype(np.float32)
        wt/=wt.sum()
        mean=(inp[:,:n]*wt[None,:,None]).sum(1,keepdims=True)
        sd=np.sqrt(((inp[:,:n]-mean)**2*wt[None,:,None]).sum(1,keepdims=True)).clip(.07)
        hyd=((inp-mean)/sd).clip(-5,5)
        poly=np.concatenate((hyd,.34*(hyd[:,:,:4]**2-1.)),axis=-1)
        target_avg=(actual*wt[None,:,None]).sum(1,keepdims=True)
        poly_avg=(poly[:,:n]*wt[None,:,None]).sum(1,keepdims=True)
        poly=poly-poly_avg
        left=poly[:,:n].transpose(0,2,1)*wt
        coeff=np.linalg.solve(left@poly[:,:n] + l2*np.eye(poly.shape[-1],dtype=np.float32),left@(actual-target_avg))
        response=target_avg+poly@coeff
        error=(actual-response[:,:n]).transpose(1,0,2)
        c=np.average(regional[:n],axis=0,weights=wt)
        regional_sd=np.sqrt(np.average((regional[:n]-c)**2,axis=0,weights=wt)).clip(.12)
        z=(regional-c)/regional_sd / regional.shape[-1]**.5
        kernel=z@z[:n].T
        norms=(z*z).sum(1)
        delta=(norms[:,None]+norms[None,:n]-2*kernel).clip(0)
        kernel=.68*np.exp(-delta/2.4)+.32*np.exp(-delta/9.0)+.14*kernel
        k=kernel[:n].copy()
        k.flat[::n+1]+=alpha/(wt*n)
        strength=cho_solve(cho_factor(k,check_finite=False),kernel[n:].T.copy(),check_finite=False).T
        p=coords[:,n:] + (response[:,n:] + (strength@error.reshape(n,-1)).reshape(len(rows)-n,2450,4).transpose(1,0,2))*divisor
        if mode=='vapor':
            p[...,0]=100*p[...,0]/water_pressure(p[...,1])
        p[...,0].clip(0,100,out=p[...,0])
        corrected=base.copy()
        corrected[valid]=p.transpose(1,0,2)
        out[key]=corrected
    return out

def terrain_edges(d,mode):
    iy,ix = np.indices(d.dem.shape)
    arr = d.dem
    s = gaussian_filter(arr,1.5)
    valley = arr-gaussian_filter(arr,3.2)
    east,north = np.gradient(s)[::-1]
    features = []
    ids = []
    for dy,dx in ((-2,0),(-1,-1),(-1,0),(-1,1),(0,-2),(0,-1),(0,0),(0,1),(0,2),
                  (1,-1),(1,0),(1,1),(2,0)):
        y,x = (iy+dy).clip(0,69),(ix+dx).clip(0,34)
        spatial = np.exp(-(dy*dy+dx*dx)/4)
        height = (arr[y,x]-arr)/mode
        orientation = (east[y,x]-east)**2 + (north[y,x]-north)**2
        e = np.exp(-.5*height**2 - .35*((valley[y,x]-valley)/mode)**2 - orientation/(2*350**2))
        features.append((spatial*e).ravel())
        ids.append((y*35+x).ravel())
    weights = np.asarray(features, dtype=np.float32)
    weights /= weights.sum(0)
    return np.stack(ids), weights


def graph_filter_map(fields,edges):
    idx, weight = edges
    output = np.zeros_like(fields)
    for other,coeff in zip(idx,weight):
        output += fields[:,other]*coeff[None,:,None]
    return output


def connect_weather(d,rows,values,step):
    stamp = d.elapsed[rows]
    tgt = np.searchsorted(stamp,stamp+step).clip(0,len(rows)-1)
    same = (stamp[tgt]==stamp+step)&(stamp[tgt]//24==stamp//24)
    return np.where(same[:,None,None],values[tgt],values)


def graph_alternatives(d,fit,query,base):
    w = d.weights(fit,38,.65)
    climatology = d.hourly(d.y,fit,w)[d.hours[query]]
    anomaly = base-climatology
    early = d.hours[query]==0
    gf = graph_filter_map(anomaly,terrain_edges(d,245))
    gg = graph_filter_map(anomaly,terrain_edges(d,475))
    gf2 = graph_filter_map(gf,terrain_edges(d,245))
    rf = .5*(connect_weather(d,query,anomaly,-3)+connect_weather(d,query,anomaly,3))-anomaly
    fine = anomaly - gaussian_filter(anomaly.reshape(-1,70,35,4),(0,2.2,2.2,0),mode='reflect').reshape(anomaly.shape)
    matrices = {
        'difusion_valle_suave':.37*(gf-anomaly),
        'difusion_valle_media':.39*(gf2-anomaly),
        'difusion_valle_amplia':.37*(gg-anomaly),
        'difusion_tiempo_relieve':.33*(gf-anomaly)+.14*rf,
        'detalle_relieve':.17*(anomaly-gf),
        'fine_calibrar_amplitud':-.22*fine,
        'calibrar_amplitud_gruesa':-.18*(anomaly-fine),
        'calibrar_clima':-.13*anomaly,
    }
    out = {}
    for name, update in matrices.items():
        now = base + update
        now[early] = base[early]
        now[...,0].clip(0,100,out=now[...,0])
        out[name] = now
    return out

RECURRENT_TERRAIN_TRIALS = {
    'relieve_recurrente': (.65, 34., 8813, 24, (8,16,24)),
    'relieve_sin_estado': (0., 37., 8813, 24, (8,16,24)),
}


def topography_terrain(d):
    """Base estática de laderas, valles y exposición a barlovento en varias escalas."""
    dem = d.dem.astype(np.float32) / 1000.
    rr, cc = np.indices(dem.shape,dtype=np.float32)
    sm = gaussian_filter(dem,1.3,mode='reflect')
    dy, dx = np.gradient(sm)
    fine_fields = [dem-gaussian_filter(dem,1.2), dem-gaussian_filter(dem,3.4),
                   sm-gaussian_filter(dem,5.0),dx,dy,np.hypot(dx,dy)]
    high_fields = [dem]
    for phi in (0., np.pi/2, np.pi, 3*np.pi/2):
        angular = []
        for steps in (2.,4.,7.,11.):
            z = map_coordinates(sm,(rr+steps*np.sin(phi),cc+steps*np.cos(phi)),order=1,mode='nearest')
            angular.append((z-sm)/(3*steps))
        high_fields.append(np.maximum.reduce(angular))
    static = torch.as_tensor(np.stack(fine_fields+high_fields), dtype=torch.float32)[None]
    high = static - F.interpolate(F.avg_pool2d(static,5),scale_factor=5,mode='bilinear',align_corners=False)
    high = (high / high.square().mean((-2,-1),keepdim=True).sqrt().clamp_min(.006)).clamp(-5,5)
    small = F.avg_pool2d(static,5)
    small = (small-small.mean((-2,-1),keepdim=True)) / small.std((-2,-1),keepdim=True).clamp_min(.008)
    return small, high


def full_day_drivers(d,fit,w):
    length = len(d.x)
    indexes = np.arange(length)
    hours = d.hours
    midday = d.elapsed-hours
    points = midday[:,None] + np.array([0,3,6,9,12,15,18,21,23])
    near = np.searchsorted(d.elapsed,points).clip(0,length-1)
    exists = d.elapsed[near]==points
    near = np.where(exists,near,indexes[:,None])
    seq = d.x[near]
    zero = seq[:,0]
    large_range = d.x[d.offsets[6]]-d.x[d.offsets[-6]]
    local = d.x[d.offsets[3]]-d.x[d.offsets[-3]]
    daily_av = seq.mean(1)
    z = np.concatenate((d.x,d.ext,zero, daily_av, d.x-zero,local,large_range,seq[:,6]-seq[:,2]),axis=-1)
    mean = np.stack([np.average(z[fit[hours[fit]==k]],axis=0,weights=w[hours[fit]==k]) for k in range(24)])
    dev = z-mean[hours]
    scale = np.sqrt(np.average(dev[fit]**2,axis=0,weights=w)).clip(.09)
    absolute_mean = np.average(z[fit],axis=0,weights=w)
    absolute_scale = np.sqrt(np.average((z[fit]-absolute_mean)**2,axis=0,weights=w)).clip(.09)
    matrix = np.concatenate((dev/scale, (z-absolute_mean)/absolute_scale),axis=-1).clip(-6,6)
    climate = np.column_stack((d.calendar[:,:4], hours/23, np.exp(-hours/4),
                                exists.mean(1), np.maximum(0,np.cos((hours-17.2)*np.pi/12))))
    return torch.from_numpy(matrix.transpose(0,3,1,2).copy()), torch.from_numpy(climate.astype(np.float32))


def sequences_for(d,rows):
    stamp = d.elapsed[rows]
    days = np.unique(stamp//24)
    keys = (24*days[:,None,None]+np.arange(3)[None,:,None]+3*np.arange(8)[None,None,:]).reshape(-1,8)
    ix = np.searchsorted(stamp,keys).clip(0,len(rows)-1)
    okay = stamp[ix]==keys
    # Un horizonte GFS disponible puede servir de contexto aunque WRF no tenga etiqueta.
    gfs_index = np.searchsorted(d.elapsed,keys).clip(0,len(d.elapsed)-1)
    valid = d.elapsed[gfs_index]==keys
    fallback = gfs_index[np.arange(len(keys)),valid.argmax(1)][:,None]
    return np.where(valid,gfs_index,fallback),ix,okay


class SpatialResidualLayer(nn.Module):
    def __init__(self,width,dilation):
        super().__init__()
        self.a = nn.Conv2d(width,width,3,dilation=dilation,padding=dilation)
        self.b = nn.Conv2d(width,width,3,padding=1)
        self.norm = nn.GroupNorm(4,width)

    def forward(self,x):
        return x + .5*self.b(F.silu(self.norm(self.a(x))))


class TerrainSequenceWRF(nn.Module):
    def __init__(self,channels,width,grid,small,high):
        super().__init__()
        self.register_buffer('grid',grid)
        self.register_buffer('topography',small)
        self.register_buffer('terrain_basis',high)
        self.encoder = nn.Sequential(nn.Conv2d(channels,width,1),nn.SiLU(),
                                     SpatialResidualLayer(width,1),SpatialResidualLayer(width,2))
        self.phase = nn.Linear(8,width)
        self.topo_encoder = nn.Conv2d(small.shape[1],width,1)
        self.recurrent = nn.GRU(width,width//2,bidirectional=True,batch_first=True)
        self.coarse = nn.Sequential(SpatialResidualLayer(width,1),nn.Conv2d(width,4,1))
        self.modulation = nn.Sequential(nn.Conv2d(width,width,3,padding=1),nn.SiLU(),
                                        nn.Conv2d(width,4*high.shape[1],1))
        nn.init.normal_(self.modulation[-1].weight,std=.012)
        nn.init.zeros_(self.modulation[-1].bias)
        nn.init.normal_(self.coarse[-1].weight,std=.022)
        nn.init.zeros_(self.coarse[-1].bias)

    def forward(self,raw,clock):
        b,t,c,y,x = raw.shape
        features = self.encoder(raw.reshape(b*t,c,y,x))
        small = F.grid_sample(features,self.grid.expand(b*t,-1,-1,-1),padding_mode='border',align_corners=True)
        small = small + self.phase(clock.reshape(b*t,-1))[:,:,None,None] + .42*self.topo_encoder(self.topography)
        _,width,hi,wi = small.shape
        time_series = small.reshape(b,t,width,hi,wi).permute(0,3,4,1,2).reshape(b*hi*wi,t,width)
        past_future,_ = self.recurrent(time_series)
        mixed = (time_series + past_future).reshape(b,hi,wi,t,width).permute(0,3,4,1,2).reshape(b*t,width,hi,wi)
        low = F.interpolate(self.coarse(mixed),scale_factor=5,mode='bilinear',align_corners=False)
        coeff = F.interpolate(self.modulation(mixed),scale_factor=5,mode='bilinear',align_corners=False)
        fine = (coeff.reshape(b*t,4,self.terrain_basis.shape[1],70,35)*self.terrain_basis[:,None]).sum(2)
        output = low + fine*.35
        return output.reshape(b,t,4,70,35)


def terrain_trajectory_maps(d,fit,query,configs,threads=4):
    torch.set_num_threads(threads)
    torch.set_float32_matmul_precision('highest')
    geometry = torch.as_tensor(d.ij.reshape(2,70,35))
    gx = torch.stack((geometry[1]/6-1,geometry[0]/8-1))[None]
    grid = F.avg_pool2d(gx,5).permute(0,2,3,1)
    small, high = topography_terrain(d)
    train_gfs, train_y, present = sequences_for(d,fit)
    enough = present.sum(1)>=5
    train_gfs, train_y, present = train_gfs[enough], train_y[enough], present[enough]
    test_gfs, test_y, test_present = sequences_for(d,query)
    groups_with_test = test_present.any(1)
    test_gfs, test_y, test_present = test_gfs[groups_with_test], test_y[groups_with_test], test_present[groups_with_test]
    v_weight = torch.tensor((1.06,1.10,.98,1.09)).reshape(1,1,4,1,1)
    results = {}
    for name, (init, days, seed, width, checkpoints) in configs.items():
        torch.manual_seed(seed)
        response, baseline, w = constructed_target(d,fit,query,days,init)
        x, clock = full_day_drivers(d,fit,w)
        target = torch.from_numpy(response.reshape(len(fit),70,35,4).transpose(0,3,1,2).copy())
        loss_w = torch.from_numpy(w[train_y] * present)
        net = TerrainSequenceWRF(x.shape[1],width,grid,small,high)
        opt = torch.optim.AdamW(net.parameters(),lr=.0014,weight_decay=.054)
        schedule = torch.optim.lr_scheduler.CosineAnnealingLR(opt,T_max=max(checkpoints),eta_min=.0002)
        batch_size = 6
        for epoch in range(1,max(checkpoints)+1):
            net.train()
            for ix in torch.randperm(len(train_gfs)).split(batch_size):
                context = x[train_gfs[ix]]
                phase = clock[train_gfs[ix]]
                goal = target[train_y[ix]]
                wt = loss_w[ix]
                rate = .13 * torch.rand(len(ix),1,1,1,1)
                other = (wt.flip(0)>0)[:, :, None, None, None]
                goal = goal.lerp(goal.flip(0),rate*other)
                context = context.lerp(context.flip(0),rate*other) + torch.randn(1,1,x.shape[1],1,1)*.017
                output = net(context,phase)
                per_time = ((output-goal).square()*v_weight).mean((2,3,4))
                loss = (per_time*wt).sum()/wt.sum().clamp_min(.02)
                opt.zero_grad(set_to_none=True)
                loss.backward()
                nn.utils.clip_grad_norm_(net.parameters(),2.)
                opt.step()
            schedule.step()
            if epoch in checkpoints:
                net.eval()
                if len(fit) == len(d.y) and epoch == max(checkpoints):
                    save_neural("relieve_recurrente", net)
                with torch.inference_mode():
                    value = torch.cat([net(x[ids],clock[ids]) for ids in np.array_split(test_gfs,max(1,(len(test_gfs)+7)//8))])
                    value = value.numpy().transpose(0,1,3,4,2).reshape(len(test_gfs),8,2450,4)
                residual = np.empty((len(query),2450,4),dtype=np.float32)
                positions = test_y[test_present]
                if len(positions)!=len(query) or len(np.unique(positions))!=len(query):
                    raise ValueError('Las secuencias no cubren una vez cada hora de evaluación.')
                residual[positions] = value[test_present]
                results[f'{name}_{epoch}'] = dclip((baseline+residual)*REF_NUM)
                print(f'{name} | época {epoch}',flush=True)
    return results

REGIMEN_CONFIG = {
    "start": {
        "inicio_gradientes_bicubicos": 0.47,
        "inicio_identidad_bilineal": 0.18
    },
    "phase": [
        {
            "name": "relieve_recurrente_24",
            "band": "baja",
            "weight": 0.1,
            "variable": 1,
            "hours": [
                3,
                6
            ]
        },
        {
            "name": "difusion_tiempo_relieve",
            "band": "todo",
            "weight": -0.55,
            "variable": 3,
            "hours": [
                3,
                6
            ]
        },
        {
            "name": "relieve_recurrente_24",
            "band": "baja",
            "weight": 0.1,
            "variable": 1,
            "hours": [
                9,
                12
            ]
        },
        {
            "name": "difusion_tiempo_relieve",
            "band": "todo",
            "weight": 0.55,
            "variable": 2,
            "hours": [
                9,
                12
            ]
        },
        {
            "name": "relieve_recurrente_24",
            "band": "baja",
            "weight": 0.1,
            "variable": 3,
            "hours": [
                15,
                18,
                21
            ]
        }
    ]
}

REGIMEN_CSV = 'submission_pucp_ajuste_fino.csv'

def modelo_regimen_relieve(data, fit, query, base):
    with threadpool_limits(limits=HILOS_CPU, user_api="blas"):
        maps = identity_cold_maps(data, fit, query, base, {k: PRIOR_INITIAL_TRIALS[k] for k in REGIMEN_CONFIG["start"]})
        maps.update(graph_alternatives(data, fit, query, base))
        maps.update(terrain_trajectory_maps(data, fit, query, {"relieve_recurrente": RECURRENT_TERRAIN_TRIALS["relieve_recurrente"]}, HILOS_CPU))
        return start_and_phase_maps(data, query, base, maps, REGIMEN_CONFIG["start"], REGIMEN_CONFIG["phase"])

def ejecutar_regimen_relieve():
    tic = perf_counter()
    folder = find_data(Path(CARPETA_DATOS) if CARPETA_DATOS else None)
    data = WeatherData(folder)
    configure(folder, HILOS_CPU)
    template, needed, inverse, row, col = read_template(folder)
    query = needed.numpy()
    prior_file = Path(CSV_BASE_050211) if CSV_BASE_050211 else folder / CSV_NUEVO_CICLO
    if CSV_BASE_050211 and not prior_file.is_file():
        raise FileNotFoundError(prior_file)
    if not prior_file.is_file():
        print("Reentrenando el modelo del ciclo diario a partir de los datos oficiales", flush=True)
        prior_file = ejecutar_ciclo()
    base = referencia_desde_csv(prior_file, template, inverse, row, col, len(query))
    print(f"Referencia para el ajuste: {prior_file.name}", flush=True)
    fit = np.arange(len(data.y), dtype=np.int64)
    print(f"Entrenamiento final: {len(fit)} horas | {len(query)} horas evaluadas", flush=True)
    adjusted = modelo_regimen_relieve(data, fit, query, base)
    output = Path(CARPETA_SALIDA) / REGIMEN_CSV
    emitir_csv(template, adjusted, inverse, row, col, output)
    print(f"Tiempo total: {(perf_counter() - tic) / 60:.1f} min", flush=True)
    return output


'''

VALLEYS_SOURCE = r'''
"""Hackathon IA PUCP 2026 · Valles y exposición al viento.

Requiere NumPy, SciPy, pandas y threadpoolctl.

Uso desde una terminal con los cuatro datos oficiales y el CSV de Ajuste Fino:

    python PUCP_Valles_y_Exposicion.py --datos ./data --base ./submission_pucp_ajuste_fino.csv

En Colab puedes pegar el código completo en una celda. Sube el CSV de Ajuste
Fino a /content o /content/data. Los datos oficiales se descargan de Kaggle
cuando no hay una copia local (carpeta o ZIP).
Produce submission_pucp_valles_exposicion.csv. No envía nada a Kaggle.

La rama dinámica calibra desplazamiento, evolución y canalización del viento.
La rama física incorpora exposición orográfica, ventilación, insolación potencial
y depresión del punto de rocío. Ambos coeficientes se ajustaron con predicciones
fuera de muestra del modelo anterior, generadas en cortes cronológicos.

--historial-oof permite reestimar los coeficientes con los siete archivos
base50276_*.npz, con claves query (índices de train.npz) y pred (WRF previsto
sin usar las etiquetas del bloque), usando las fechas del protocolo original.

Referencias de las variables derivadas:
  Dujardin y Lehning, Wind-Topo, 10.1002/qj.4265
  Dujardin y Lehning, adaptación del viento al terreno, 10.1175/AIES-D-22-0034.1
  Ding et al., normalización direccional, 10.1029/2025EA004991
  Fiddes y Gruber, TopoSCALE, 10.5194/gmd-7-387-2014
"""



import argparse
import importlib.util
import shutil
import subprocess
import sys
from collections import defaultdict, namedtuple
from contextlib import contextmanager
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile

import numpy as np
import pandas as pd
from scipy.ndimage import gaussian_filter, map_coordinates
from threadpoolctl import threadpool_limits

REF = np.array([25.360, 2.0652, 2.6776, 2.0876], dtype=np.float32)
SCALE = np.array([REF[0], REF[1], 2.4, 2.4], dtype=np.float32)
SHAPE = (70, 35)
STEPS = (1, 2, 4, 7)
Calibration = namedtuple("Calibration", "name quarter days penalty alpha angle")



DYN_WEIGHT = 0.36
PHYS_WEIGHT = np.array([0.25, 0.1, 0.2, 0.2], dtype=np.float32)


GEO_COEFFICIENTS = np.array([[-2.93647721e-02,  4.95124646e-02,  3.33330892e-02, -6.72395751e-02,  7.47238845e-02,  4.71813791e-03,
   1.02332801e-01,  5.23406453e-02, -3.84863652e-02,  5.66577306e-03, -6.42863661e-02,  3.26831527e-02,
   0.00000000e+00,  0.00000000e+00,  0.00000000e+00,  0.00000000e+00,  0.00000000e+00],
 [-2.81881392e-02,  6.40831189e-03,  2.05182713e-02, -2.10802238e-02, -1.78719906e-03, -1.87313627e-03,
   2.85167042e-02,  6.00497238e-03, -2.27628034e-02,  2.66708061e-02, -7.17579154e-03,  1.84985586e-02,
   0.00000000e+00,  0.00000000e+00,  0.00000000e+00,  0.00000000e+00,  0.00000000e+00],
 [-4.32392769e-02,  7.71610811e-02,  2.67639337e-03,  1.55666785e-04, -3.85951623e-03, -8.71729776e-02,
  -1.11722285e-02,  1.36789074e-02, -1.19908126e-02, -6.01035766e-02, -3.36827524e-02,  1.37493359e-02,
  -7.32368454e-02, -1.35983350e-02,  2.74512768e-02, -3.68342698e-02,  3.50459740e-02],
 [-7.64369266e-03,  9.17220339e-02,  3.84018123e-02, -6.02045804e-02, -5.90717830e-02, -6.57323908e-05,
  -1.54178124e-02,  3.57037000e-02,  6.67281589e-03, -1.39371837e-02, -4.33386937e-02,  4.79554273e-02,
   4.25167056e-03, -1.25820069e-02, -6.09183349e-02, -3.52786221e-02, -2.74565648e-02]], dtype=np.float32)


PHYS_COEFFICIENTS = np.array([[[ 8.15810112e-04, -2.36058980e-03,  2.07726425e-03,  7.20669923e-05,  5.33594750e-03,  1.01044192e-03],
  [-1.28620286e-02,  3.39439022e-04, -7.67441886e-03, -5.70062548e-03,  2.52165832e-03,  3.12429131e-03],
  [ 5.22419903e-03,  1.05159753e-03,  3.35288630e-03,  2.23423331e-03, -2.92528770e-03,  2.95886508e-04],
  [ 6.79455698e-02, -1.53540662e-02, -1.68031571e-03, -1.63113489e-03,  8.02778639e-03, -3.45180416e-03],
  [ 1.56667772e-06, -3.15963371e-05,  2.00918839e-05,  1.16953852e-05, -1.83373977e-05, -2.99761268e-06],
  [-8.02493189e-03,  3.41563858e-03,  1.65569526e-03, -5.15360909e-04,  5.19813620e-04, -2.74523790e-03],
  [ 2.39578392e-02,  7.58514646e-03, -2.40470422e-03,  8.71225318e-04,  1.40215200e-03, -7.98025925e-04],
  [ 2.06782809e-03,  2.03259196e-02, -7.03721913e-03, -4.66506742e-03,  1.22467577e-02,  4.69233579e-04],
  [-2.20859819e-03,  4.29963402e-04, -3.30588804e-03, -3.69921490e-03,  4.50614886e-03,  9.01854539e-04],
  [-4.34479676e-03, -7.19272625e-03,  2.63260072e-03,  8.42882879e-03, -1.37936249e-02, -2.27943319e-03],
  [-1.93515734e-03,  6.27487141e-04, -4.30829648e-04,  1.54976151e-03,  1.41483347e-03,  7.77613313e-04],
  [ 8.06578156e-03, -6.99005276e-03, -5.47079230e-03,  6.41235104e-03,  8.59915745e-04, -5.52239502e-03],
  [-3.91819282e-03,  6.35661837e-03, -5.18980948e-03, -4.85824561e-03,  1.76654401e-04, -4.19942895e-03],
  [ 2.21171882e-04,  4.84808319e-04, -4.50645061e-03, -3.19038634e-03,  5.57704456e-03, -4.74741356e-03],
  [-5.90364169e-03,  1.09487157e-02, -9.56519321e-03,  2.59364932e-03,  9.56754666e-03,  4.13144194e-03],
  [ 1.17044719e-02, -1.75556855e-03,  2.41679791e-03,  1.84958742e-03, -1.30695000e-03, -1.86202407e-03],
  [ 5.78563660e-03,  1.57065934e-03, -3.44784511e-03,  3.73239350e-03,  3.95586388e-03, -6.66900072e-03],
  [ 4.88524744e-03, -3.72609915e-03, -5.19808149e-04,  6.45073887e-04, -1.46596611e-03, -1.56658923e-03],
  [-1.69393828e-03,  2.01790570e-03, -2.62357295e-03,  1.23248156e-03, -5.91700152e-03,  5.86380670e-03],
  [ 6.45462610e-03, -5.27804857e-03,  3.19654262e-03, -2.26363167e-03,  9.69069544e-03, -3.30713158e-03],
  [-1.05517160e-03, -8.62508256e-04, -3.86869116e-03, -3.89845786e-03,  2.82655121e-03,  2.97843060e-03],
  [ 1.87924504e-02,  3.17818625e-03,  1.02769695e-02,  3.43631767e-03, -2.91541219e-03, -2.46285368e-03],
  [ 1.22251557e-02, -1.55317795e-03,  3.10505670e-03,  5.23936423e-03, -3.79619189e-03, -2.83969380e-03],
  [ 2.68792617e-04, -1.57931796e-03,  3.98389995e-03, -2.70644412e-03,  1.11731356e-02, -3.38788866e-03],
  [ 3.28648766e-03, -3.82946525e-03, -7.98843568e-04, -6.35558134e-03,  9.81701724e-03, -3.73481703e-03],
  [-1.82153229e-02, -1.77333178e-03, -2.41870759e-03,  1.38687284e-03, -1.12170551e-03, -3.45015782e-03],
  [-1.23863593e-02,  1.01219909e-02, -2.87862937e-03,  5.69225801e-03,  7.51172984e-03, -6.53566734e-04],
  [ 2.76903016e-03, -1.40133116e-03,  6.57755602e-03, -3.90049373e-03, -1.20754866e-02, -4.44171624e-03],
  [ 1.24277524e-03,  1.44301227e-03,  1.17815871e-04,  1.53847551e-03,  3.38009372e-03, -1.06462454e-02],
  [ 1.54144445e-03,  8.72676447e-03,  1.95937813e-03,  7.48014124e-03,  1.35872541e-02, -1.68297498e-03],
  [ 2.83538434e-03, -7.66848912e-03, -2.32021650e-03,  2.14170868e-04, -4.23591444e-03,  4.95536602e-04],
  [ 1.27050541e-02,  1.54945056e-03,  5.48630953e-03, -4.91540739e-03,  7.62457930e-05, -1.86015142e-03],
  [-6.14357973e-03,  7.16561172e-03, -1.12189539e-02,  2.39466713e-03,  2.80001434e-04,  6.46919885e-04],
  [-4.53092717e-03,  2.25590775e-03,  3.80777870e-03,  2.01939046e-03,  1.57407497e-03, -1.93616690e-03],
  [-6.40882761e-04,  1.40543038e-03,  8.09238583e-04, -3.11542489e-03, -6.02077274e-03, -1.37380324e-04],
  [ 9.77511285e-04, -1.45439419e-03,  1.67391740e-03,  3.59160797e-04, -2.29855999e-03, -6.57884357e-03],
  [-1.80997260e-04,  1.38493686e-03,  7.87541503e-04, -1.33856339e-03, -5.53651433e-03, -4.66827396e-03],
  [ 3.01034516e-03,  5.40810346e-04, -1.18384382e-03,  1.02480932e-03,  2.89411191e-03, -9.06709407e-04],
  [ 2.09285272e-03,  7.27214268e-04,  3.04031582e-03, -1.83133048e-03, -7.85404444e-03, -1.42060523e-03],
  [ 3.92256165e-03, -8.75791768e-04,  7.83800861e-05, -1.17407669e-03, -3.26567591e-04, -2.37746607e-03],
  [-2.26566208e-05,  1.91622879e-04,  4.61858319e-04,  1.54690072e-03, -1.58535491e-03, -2.27261870e-03],
  [ 2.26963857e-06, -1.64830126e-05,  3.59240494e-06,  4.78248467e-06, -4.58320483e-06, -9.40580435e-07],
  [-5.06488220e-08,  1.19546300e-07, -6.92614549e-07,  2.63152799e-07,  1.06616039e-06, -2.42701191e-07],
  [ 1.02450233e-02,  3.68118141e-04, -1.97317149e-03,  2.17409502e-03,  6.01278758e-03,  5.67814219e-04],
  [-2.47080927e-04, -4.71674232e-03, -2.47196387e-03, -5.70448861e-03,  6.97557628e-03, -2.04648380e-03],
  [-1.77223235e-03,  4.83559631e-03,  5.64956432e-03,  1.75937824e-02,  3.46107729e-04, -1.42488219e-02],
  [ 1.17563112e-02, -2.96868267e-03, -7.28131505e-03, -5.58607455e-04,  2.93946522e-03,  7.43346149e-03],
  [-2.32895464e-03,  4.98234341e-03, -1.01414239e-02, -2.21082452e-03,  6.93082530e-03,  3.32408352e-03],
  [-1.51423470e-03,  7.87057262e-03,  4.05782927e-03, -5.25261369e-03,  1.96744851e-03, -1.31347813e-04],
  [ 4.68647759e-03,  5.78798004e-04,  9.42746550e-03,  4.01074300e-03, -2.39777123e-03, -9.99851059e-03],
  [ 3.45761247e-04, -7.80284754e-05, -7.97190983e-03, -2.82018003e-03,  1.20897801e-03, -9.49336332e-04],
  [ 2.23017787e-03, -1.18568889e-03,  4.76619601e-03, -1.42491749e-02, -3.44899576e-03, -2.33457587e-03],
  [-2.30457983e-03,  5.13321487e-04, -2.06431840e-03, -2.40372331e-03, -8.23847600e-04,  4.12621856e-04],
  [-1.26157945e-03, -6.54451898e-04, -2.70073488e-03, -5.60340099e-03, -7.42733246e-04, -9.72357346e-04]],

 [[ 5.85015863e-03, -9.55200940e-03,  1.12238862e-02,  7.35170534e-03,  7.05305161e-03, -1.22209080e-03],
  [-5.83167675e-05, -1.33173158e-02, -4.77794354e-04, -5.42521651e-04, -1.18608633e-02, -3.88854835e-03],
  [ 9.83303506e-03, -5.64362016e-03,  3.72383604e-03,  2.31904839e-03, -2.54807645e-03, -1.93521337e-05],
  [ 9.80567187e-02, -1.12026269e-02, -9.01330356e-03,  1.28945913e-02,  1.27772652e-02, -2.19110353e-03],
  [-6.12555421e-04, -1.85591856e-03,  1.90148456e-03,  1.78707915e-03,  1.09433103e-03, -3.34008684e-04],
  [-4.86546708e-03,  1.05638513e-02,  4.90651559e-03,  4.60952986e-03, -7.23824836e-03, -6.85438979e-03],
  [ 3.55880819e-02,  1.01438491e-02,  8.38625710e-03, -6.94793882e-04,  1.06903752e-02, -1.04776761e-02],
  [-1.03918388e-02, -7.52829807e-03,  6.89522270e-03, -2.72109573e-05, -4.19758493e-04,  6.56285603e-03],
  [ 5.88478846e-03, -6.85509294e-05, -9.95438895e-04, -3.53996293e-03, -1.26029458e-02,  6.57994300e-04],
  [-4.24377993e-02, -1.86156444e-02,  6.04986353e-03,  9.30614024e-03, -1.23458551e-02,  7.54714059e-03],
  [-3.12405662e-03, -4.81500197e-03,  1.92928629e-03,  6.48279767e-03,  5.60807437e-03,  4.46929684e-04],
  [-2.40062196e-02,  1.88907969e-03,  1.11689968e-02,  2.51472611e-02,  4.06309776e-03, -1.47335287e-02],
  [-9.90354363e-03,  1.28290588e-02, -5.59277274e-03, -5.23323705e-03,  3.58613394e-03, -2.78639351e-03],
  [-1.16138039e-02,  1.60410590e-02, -4.47546272e-03,  6.83432026e-03, -1.69810595e-03, -1.10480934e-02],
  [-5.37807448e-03,  1.24768727e-02, -1.11308582e-02, -7.93902110e-03,  9.63810924e-03,  9.47777927e-03],
  [ 9.13133938e-03, -5.42827277e-03,  1.11309392e-02,  7.17141246e-03,  1.53785357e-02,  9.94536094e-03],
  [-6.47068676e-03, -3.00984690e-03, -9.76573024e-03,  2.19444372e-03,  8.36225227e-03, -1.43881198e-02],
  [ 4.49954439e-03, -2.98289186e-03,  7.97191635e-03,  8.89520254e-03, -1.45484889e-02, -4.89014992e-03],
  [ 1.81902794e-03,  2.56662257e-03, -3.95764550e-03, -2.21536681e-03, -9.81335877e-04,  6.22662716e-03],
  [ 2.37925258e-03, -4.42180596e-03,  8.15329142e-03,  7.13393139e-03, -8.84149398e-04, -5.01800142e-03],
  [ 2.35232012e-03, -1.67164457e-04, -1.97858992e-03, -7.34489085e-03,  1.36329164e-03,  5.69606526e-03],
  [ 4.11951169e-03,  2.45878217e-03,  2.44311560e-02, -1.30146625e-03, -3.26731568e-03, -3.99413286e-03],
  [ 1.64822564e-02,  3.78736923e-03,  9.96539276e-03,  7.87377264e-03, -1.66389265e-03, -6.98206853e-03],
  [ 3.62623941e-05, -5.76955499e-03,  1.12664411e-02,  6.76696468e-03,  7.01672351e-03, -6.87505817e-03],
  [ 4.92878538e-03, -1.39278430e-03,  4.44616796e-03, -7.63226161e-03,  3.89148202e-03, -2.16998998e-03],
  [-2.26042103e-02, -6.54516881e-03, -4.54712426e-03,  4.97929333e-03,  8.75860278e-04, -5.54676680e-03],
  [-1.23544419e-02,  4.23728582e-03, -3.87766026e-03,  1.34196377e-03,  7.36988941e-03,  3.28541128e-03],
  [ 3.24126589e-03, -4.98013385e-03,  1.73803270e-02,  1.54575694e-03, -2.14532502e-02, -2.73746368e-03],
  [ 6.70233648e-03, -4.87979315e-03,  1.89784286e-03,  7.67061068e-03,  1.91405695e-03, -3.33425440e-02],
  [ 4.33126325e-03, -1.16619613e-05,  5.38939657e-03,  5.75530296e-03,  1.04059791e-02, -8.51754658e-03],
  [-2.77800951e-03, -1.35720605e-02, -6.29297551e-03,  8.58087651e-03, -2.66722287e-03, -2.47771182e-04],
  [ 1.72928199e-02, -6.14096597e-03,  1.72221567e-02, -1.24599608e-02, -1.27387010e-02, -1.02493186e-02],
  [-6.95019821e-03,  4.00794996e-03, -1.36070270e-02,  3.52212857e-03, -8.96920916e-03,  1.23045163e-03],
  [-3.28656775e-03, -1.58817996e-03,  1.17901694e-02,  9.23150964e-03,  2.79323547e-04, -1.12701217e-02],
  [-3.31414840e-03,  3.55049782e-03, -5.72029967e-05, -1.42821833e-03, -1.94442868e-02, -4.38635470e-03],
  [ 1.49336678e-03, -6.36812160e-03,  5.39616589e-03,  6.48316927e-03, -1.52044196e-03, -1.90063734e-02],
  [-1.56950625e-03,  5.13713248e-03, -6.60612201e-03,  2.81015062e-04, -5.28851850e-03, -1.28674759e-02],
  [ 8.11938476e-03, -3.35590215e-03, -1.84545887e-03, -2.89177668e-04,  5.64389024e-03,  3.03368387e-03],
  [-1.95967266e-03,  3.65346612e-04,  6.03200728e-03,  1.11003884e-03, -1.92187931e-02, -6.29590452e-03],
  [ 1.45184353e-03, -1.45067787e-03,  2.42766412e-03, -6.82306301e-04, -1.97630376e-03, -4.26162616e-04],
  [-1.21587492e-03, -1.16751296e-03,  2.36683059e-03,  4.93209483e-03, -3.18363961e-03, -4.76589240e-03],
  [ 4.32484056e-04, -1.68761972e-03,  4.02289261e-05,  1.94057263e-03, -8.08655750e-05, -1.01764570e-03],
  [-2.18566172e-04,  2.18074245e-04, -9.17173020e-05, -1.98942784e-04,  3.90672678e-04, -5.13110572e-05],
  [ 2.67078038e-02,  6.58147922e-03, -9.95882414e-03, -3.88584309e-03,  1.75829753e-02,  9.16762103e-04],
  [ 5.03249001e-03, -2.02502012e-02, -1.06067099e-02, -1.07684731e-02,  3.70240392e-04,  4.47139004e-03],
  [-5.77937253e-03, -3.19239963e-03,  3.39775672e-03,  2.65201293e-02,  2.05072016e-03, -1.53861251e-02],
  [ 1.17398780e-02, -1.62792336e-02, -1.47754643e-02, -6.79528015e-03,  1.73138399e-02,  1.49374176e-02],
  [-4.22008429e-03, -1.17403939e-02, -2.38385387e-02,  6.63699163e-03,  2.03911699e-02, -1.08329579e-03],
  [-8.66744481e-03,  4.08290140e-03,  1.39797460e-02, -4.85037314e-03,  3.34107736e-03,  9.54632927e-03],
  [ 1.13527859e-02, -1.01097765e-04,  6.10793056e-03,  1.15933910e-03, -2.00141734e-03, -5.30830119e-03],
  [ 1.78090832e-03, -4.19258280e-03, -1.73518714e-02,  1.12745317e-03,  1.51842758e-02,  1.78504223e-03],
  [ 1.13600946e-03, -3.01786442e-03,  8.01311247e-03, -3.28388177e-02, -4.73775261e-04,  5.40079037e-03],
  [ 3.13608395e-03,  3.42749828e-03, -1.09780058e-02, -1.21453777e-02, -1.10655958e-02,  3.91075015e-03],
  [ 4.17071115e-03, -3.60640435e-04, -7.21126935e-03, -2.00920124e-02, -5.97242685e-03, -3.53211799e-04]],

 [[ 6.35411311e-03, -1.42903384e-02,  1.25495009e-02,  7.63184763e-03,  1.35325240e-02,  3.95445852e-03],
  [ 6.25999691e-03, -1.25930626e-02, -5.23654185e-03,  1.32821116e-03,  4.63341223e-03,  4.09741048e-03],
  [ 2.60539260e-02, -1.22702969e-02,  1.14121474e-02,  1.02398582e-02, -1.42174575e-03,  2.14304030e-03],
  [ 8.45733583e-02, -6.10287152e-02, -1.50256855e-02,  1.71654690e-02,  7.26941135e-03,  1.56470225e-03],
  [ 3.36178811e-03,  2.58187787e-03,  1.65832124e-03,  6.94616977e-03,  7.77421007e-03,  3.44154867e-03],
  [-3.99409467e-03,  5.30633470e-03, -6.82163006e-03,  1.17513211e-02,  7.07194349e-03,  2.71192845e-03],
  [ 4.98674363e-02, -7.07843900e-03,  2.22334713e-02, -6.96055684e-03, -2.97752046e-03, -6.90298388e-03],
  [-8.36864207e-03, -5.07516880e-03,  4.78521967e-03, -2.59898114e-03, -6.54631574e-03,  1.68540992e-03],
  [-7.27620441e-03, -3.58172180e-03,  6.69571385e-03, -1.80357452e-02, -7.81480968e-03,  4.17571515e-03],
  [-3.07421312e-02,  3.72790056e-03, -1.33305155e-02,  4.88397060e-03, -4.67749406e-03,  1.68127473e-02],
  [ 9.66898981e-04, -5.11838449e-03,  1.75060565e-03,  6.58142427e-03,  5.59193920e-03,  4.02726047e-03],
  [-2.77439551e-03,  5.72559051e-03,  3.64035228e-03,  2.62065930e-03, -4.55585495e-03, -8.85107089e-03],
  [-1.46342292e-02,  1.50151225e-02, -9.51985177e-03, -1.43387429e-02, -3.43189994e-03, -1.48991751e-03],
  [-1.90419629e-02,  1.50600607e-02, -2.28952244e-03, -4.98108100e-03, -1.73676368e-02, -1.35551477e-02],
  [-8.88179615e-03,  1.39678344e-02, -9.85806063e-03, -5.99346682e-03, -2.99973297e-03,  1.50946416e-02],
  [ 4.76941466e-03, -5.30476868e-03,  1.79312934e-04, -6.74681040e-04,  9.77383461e-03,  1.04844915e-02],
  [-2.37545203e-02,  8.44376162e-03,  2.16777832e-03, -3.51750897e-03,  1.19547900e-02, -1.62710901e-02],
  [-6.17953390e-03,  2.02646595e-03,  4.15768381e-03, -1.32639590e-03, -1.99939162e-02, -7.75176566e-03],
  [ 1.68773043e-03, -2.69719423e-03,  3.17154638e-03,  3.49792745e-03, -9.19664511e-04, -3.33914137e-03],
  [-5.63742081e-03,  2.64813262e-03,  9.15781874e-03, -5.13946544e-03, -9.70965996e-03, -9.34342330e-04],
  [ 3.07773729e-03, -1.02970761e-03,  3.66149168e-03, -6.40390720e-03, -7.00563891e-03,  3.73408035e-03],
  [ 1.19522866e-02, -3.29123018e-03,  1.78920049e-02, -7.57577643e-03, -6.17455970e-03, -3.08823213e-03],
  [ 1.67297255e-02, -2.67405109e-03,  1.53808380e-02,  4.43090498e-03,  1.91824953e-03,  1.02552469e-03],
  [ 1.85517571e-03, -7.86866469e-04,  1.45798791e-02,  7.05426699e-03,  1.18816271e-02,  2.80547235e-03],
  [ 4.18945123e-03, -3.21939238e-04,  2.09868257e-03, -1.02079241e-02, -7.03708315e-03,  6.24816073e-03],
  [-1.79159157e-02, -3.42282141e-03, -3.60640907e-03,  5.64460829e-03,  4.17689933e-03,  2.13854760e-03],
  [-3.63454968e-03, -3.96602089e-03, -3.32870265e-03,  1.93270342e-03,  9.23279615e-04,  8.10199138e-03],
  [ 1.00510231e-04,  5.02940966e-03,  4.34798468e-03,  1.29127188e-03, -5.04200347e-03,  3.38911568e-03],
  [ 9.89938620e-03, -3.31242755e-03,  8.05943552e-03, -1.24509470e-03, -5.70511853e-04, -2.18555052e-02],
  [-1.94009603e-03, -4.37729573e-03,  1.04547180e-02,  4.16538026e-03,  6.81894878e-03, -8.39660875e-03],
  [ 1.81059272e-03, -6.13638712e-03, -7.99928885e-03,  4.51896759e-03, -5.97284315e-03,  3.09868879e-03],
  [ 6.43746788e-03, -4.23436426e-03,  1.58567578e-02, -8.54402408e-03, -1.34787234e-02, -1.46457059e-02],
  [-1.78453941e-02,  9.53395013e-03, -1.70373954e-02, -3.40037979e-03, -1.46888560e-02, -5.38530840e-05],
  [-6.59838179e-03, -2.68308725e-03,  1.97740621e-03, -1.69068831e-03,  9.90462396e-03, -6.17533084e-03],
  [-4.11944184e-03,  8.69173091e-03, -5.42910304e-03,  1.26896671e-03, -5.59814647e-03, -2.71160062e-03],
  [ 4.57319431e-04, -3.64159374e-03,  6.45652739e-03,  7.76743516e-03, -7.14433473e-03, -1.35064190e-02],
  [ 8.42027075e-04,  8.40551499e-03, -4.65037115e-03, -2.25847354e-03,  1.81016373e-03, -9.86866374e-03],
  [ 5.64717641e-03, -1.04704974e-02, -2.22841030e-04,  9.22610750e-04,  5.43300237e-04, -4.83833515e-04],
  [-8.53091385e-03,  8.01365450e-03,  1.80093630e-03, -1.78988266e-03, -6.13251235e-03, -8.78736668e-04],
  [ 1.74936932e-03, -8.34000646e-04,  4.94203763e-03,  4.14743228e-03,  1.82055635e-03,  2.07944680e-03],
  [-4.12902067e-04, -9.56447853e-04,  8.37808184e-04,  3.82709462e-04, -3.06397304e-03, -5.74379787e-03],
  [ 1.98744307e-03, -3.47145251e-03,  4.63420898e-03,  2.15203725e-02, -1.67263057e-02, -5.48831746e-03],
  [-2.87611678e-04,  1.61130913e-03,  9.97986994e-04, -6.08545775e-03,  1.04138243e-03, -3.02344211e-03],
  [ 1.72461048e-02, -9.72611085e-03, -2.08813697e-03, -9.51755140e-03,  1.11108022e-02, -2.66746472e-04],
  [ 7.03189988e-03, -3.66536691e-03,  6.14611054e-05,  1.95324398e-03, -9.91300493e-03, -2.40209093e-03],
  [ 1.48035251e-02, -6.80735428e-03,  5.99591201e-03, -1.20331580e-02, -1.08135908e-04, -1.12389755e-02],
  [ 1.10561233e-02, -8.55515525e-03, -6.83310302e-03, -3.69016174e-03, -7.42414594e-03,  2.13508331e-03],
  [-1.07179265e-02, -3.44532746e-04, -2.55178772e-02,  3.37599567e-03,  8.50189477e-03, -1.93847087e-03],
  [-8.58515967e-03, -3.33340722e-03,  1.75000820e-02,  4.26481105e-03,  1.73615981e-02,  1.06578842e-02],
  [ 8.44318513e-03, -6.57909131e-03, -5.39371930e-03,  7.96756614e-03, -3.13193607e-03, -7.59741571e-03],
  [-8.68291070e-04, -5.65312756e-03, -1.17847156e-02,  1.80135714e-03,  4.40296205e-03, -9.09665177e-05],
  [-5.18225715e-04, -7.20356777e-03,  5.06809819e-03, -1.90196428e-02,  2.05678749e-03, -1.49782281e-03],
  [-2.27603246e-03,  6.26002299e-03,  2.05372577e-04, -7.06225494e-03, -1.39705902e-02,  8.11818056e-03],
  [ 1.49430707e-03,  2.75549246e-03, -3.61734466e-03, -1.55144185e-02, -6.82772975e-03, -4.30757226e-03]],

 [[ 9.35244281e-03,  3.40422732e-04, -9.16977786e-03, -1.09778773e-02,  7.11326674e-03, -3.02775786e-03],
  [ 6.53947424e-03, -4.37881844e-03, -6.41488330e-03, -5.39899513e-04, -5.48167014e-03,  2.61014653e-03],
  [ 4.45403997e-03, -9.72985569e-03,  2.43146047e-02,  2.05310956e-02, -1.53085189e-02,  1.00788129e-02],
  [ 4.09749337e-02, -4.87576984e-02,  1.98698044e-02,  1.48548614e-02,  2.77484767e-03,  1.55772315e-02],
  [ 4.73105395e-03, -3.71465529e-03,  4.43230820e-04,  4.41546319e-03, -1.00352485e-02,  5.01748640e-03],
  [ 3.77655169e-03,  1.34776958e-04, -1.79371741e-02,  1.89357884e-02,  5.61429095e-03, -5.91351232e-03],
  [ 6.30668625e-02, -2.25935075e-02, -2.74193287e-03,  1.31039098e-02, -4.26861085e-03,  5.96379349e-03],
  [ 1.37729645e-02, -2.30283868e-02,  3.37476120e-03,  1.90251030e-03, -2.73192003e-02, -6.31904230e-03],
  [-8.00588913e-03, -2.88593187e-03, -4.06880537e-03, -1.42944409e-02, -1.72813162e-02, -6.09906856e-03],
  [-1.71777364e-02,  2.90844124e-02, -3.99531089e-02, -2.86220526e-03,  3.06130527e-03, -1.77641474e-02],
  [ 2.12687510e-03, -2.81968154e-03, -3.52651207e-03,  6.36525080e-03, -2.02059397e-03,  2.47454213e-04],
  [-5.64672798e-03,  1.83655061e-02, -2.99410778e-03, -2.29559769e-03, -7.14026857e-03,  5.20705653e-04],
  [-1.19763939e-02,  8.27072095e-03, -7.49453728e-04, -1.07803792e-02,  1.30153913e-02,  1.68774422e-04],
  [-1.20708421e-02, -9.24162101e-03,  5.19893458e-03, -9.58831515e-03, -2.02614143e-02, -5.54528041e-03],
  [-2.81186355e-03,  3.19543201e-03, -2.12036353e-02,  1.43551575e-02, -2.43772268e-02,  4.85876482e-03],
  [-8.69689602e-03, -1.33505799e-02,  1.47679001e-02, -1.94192526e-03, -3.37708406e-02, -4.15742956e-03],
  [-1.29423784e-02, -1.10116024e-02,  7.35340221e-03,  2.97826901e-02,  1.48411037e-03, -1.28907748e-02],
  [ 1.82344124e-03, -7.35179521e-03, -5.89054450e-03, -8.16985313e-03, -7.17012770e-03, -4.77841124e-03],
  [-4.75582993e-03,  1.58884402e-04,  3.50374472e-03,  8.30299873e-03, -4.54946980e-03, -1.06090475e-02],
  [ 6.74238103e-03, -3.78375850e-03,  2.53992039e-04, -1.21374214e-02,  2.95182830e-03, -1.61591638e-03],
  [ 7.42588018e-04, -3.57411546e-03,  1.07916007e-02, -1.27879810e-03, -1.13280676e-02, -4.00614081e-04],
  [ 3.77453081e-02, -1.32996179e-02, -4.81534190e-03,  6.70227595e-03,  2.98874802e-03, -4.16715076e-04],
  [ 2.33358592e-02, -1.01692118e-02,  2.38995580e-03,  8.80830549e-03,  2.68974993e-03,  5.58187859e-03],
  [-2.05694203e-04,  6.39532041e-03,  1.03435786e-02, -4.83519770e-03,  2.94091715e-03,  4.49329987e-03],
  [-3.31390789e-03,  3.73394694e-04,  7.36899115e-03, -1.65585633e-02, -8.45740829e-03,  1.05167483e-03],
  [-1.22115882e-02,  4.59225994e-04,  6.33506337e-03,  1.42717110e-02, -2.43132096e-03, -2.35497579e-03],
  [-1.17778853e-02,  9.59268399e-03,  1.07799880e-02,  9.04344302e-03,  3.79567593e-03,  5.60952909e-03],
  [-3.41550913e-03,  2.69599818e-03,  2.18121391e-02, -7.06734194e-04, -6.09056791e-03,  8.92370753e-03],
  [ 1.28665837e-02, -7.55194947e-03,  1.12602571e-02, -1.25559382e-02, -3.13834217e-03, -1.50310090e-02],
  [-2.14534346e-02,  6.53820485e-03,  1.39788305e-02,  1.99940186e-02,  1.30789559e-02,  4.49895347e-03],
  [ 4.88721393e-03, -5.39932540e-03, -9.06453468e-03, -2.91407807e-03, -6.57760724e-03,  5.51816483e-04],
  [-9.29826929e-04, -2.67961156e-03,  5.42089576e-03,  4.37589874e-03,  3.89015675e-03, -6.95459032e-03],
  [-2.84431782e-02,  2.86562145e-02, -9.93129145e-03,  7.02866260e-03, -6.02769107e-03, -2.52913544e-03],
  [-3.19272187e-03,  5.46179060e-03,  4.94187791e-03, -4.65733558e-03,  4.80747921e-03,  1.78041751e-03],
  [-4.06955741e-03,  5.49596502e-03, -4.35394561e-03,  2.89156404e-03,  1.00535545e-02,  2.59681838e-03],
  [ 1.21586514e-03, -4.58296202e-03,  5.80663793e-03,  4.91995970e-03, -3.73542192e-03,  8.98439623e-03],
  [ 9.02129628e-04,  1.83541281e-03, -5.38941822e-04, -2.48737750e-03, -2.31691264e-03, -2.66889553e-03],
  [-2.21819617e-03, -1.32057001e-03,  1.40934077e-03,  4.20618191e-04, -6.04320085e-03, -4.57695313e-03],
  [-1.06285522e-02,  8.12940951e-03, -4.37435432e-04, -1.30990334e-03,  7.42397318e-03, -4.09722654e-03],
  [-3.63255851e-03,  1.87469274e-03, -3.47007276e-03,  4.79163509e-03,  6.12021470e-03, -2.86644470e-04],
  [ 1.64202077e-03, -4.90310777e-04, -1.37789210e-03,  5.61897410e-04,  1.73130690e-03, -3.48736951e-03],
  [-3.46274028e-04, -8.18324927e-03, -3.77165270e-03,  1.77661534e-02, -7.67938700e-03,  4.58401581e-03],
  [-6.65834174e-04,  1.06523617e-03, -2.85782415e-04, -3.16891191e-03, -1.85646082e-03, -3.09315918e-04],
  [ 1.12381671e-02, -1.27990488e-02, -4.75373556e-04,  4.52242275e-05, -8.28442629e-03,  1.23749010e-03],
  [ 1.02741492e-03,  1.16431555e-02, -3.62693816e-02, -4.13523335e-03,  8.07766244e-03, -1.15277326e-04],
  [ 1.41979260e-02, -4.15595993e-03,  1.70702264e-02, -4.20281701e-02,  3.81513941e-03, -6.54397253e-03],
  [ 3.15490412e-03, -1.50320749e-03, -9.76707973e-03, -4.22721542e-03, -3.39445695e-02,  1.26440506e-02],
  [-7.15795392e-03,  4.92362585e-03, -1.01322932e-02, -2.64169392e-03,  1.54441665e-03, -4.09221306e-04],
  [ 1.13206639e-04, -8.84562545e-03,  1.42633179e-02,  1.65751169e-03,  6.69117132e-03, -7.33974716e-03],
  [ 1.41459620e-02, -1.31351509e-04, -3.34952306e-03,  3.61109781e-03,  1.05083082e-03, -3.29263918e-02],
  [ 5.09313075e-03, -4.24016826e-03, -1.00830374e-02,  6.62325881e-03,  6.48916326e-03, -4.10550740e-03],
  [ 7.17390189e-03,  4.20528348e-04, -4.35186725e-04, -1.37024829e-02,  9.48296580e-03, -2.29028612e-02],
  [-2.28343578e-03,  3.65293672e-04,  1.32701015e-02,  2.14346498e-03, -1.07617872e-02,  1.03033278e-02],
  [-3.96479387e-03,  1.98520906e-03,  2.89347838e-03,  9.09878814e-04, -2.64136982e-03, -7.56245945e-03]]], dtype=np.float32)


def lookup(times, requested, fallback):
    index = np.searchsorted(times, requested).clip(0, len(times) - 1)
    return np.where(times[index] == requested, index, fallback)


def smooth(fields, sigma):
    return gaussian_filter(fields, (0, sigma, sigma, 0), mode="nearest")


def dewpoint(relative_humidity, temperature):
    celsius = temperature - 273.15
    gamma = np.log(np.clip(relative_humidity / 100, .005, 1.)) + 17.625 * celsius / (243.04 + celsius)
    return 273.15 + 243.04 * gamma / (17.625 - gamma)


def solar_axis(doy, hour, latitude, longitude):
    hour_angle = (15 * (hour - 12) + longitude) * np.pi / 180
    latitude = latitude * np.pi / 180
    declination = .409 * np.sin(2 * np.pi * doy / 365 - 1.39)
    east = -np.cos(declination) * np.sin(hour_angle)
    north = np.cos(latitude) * np.sin(declination) - np.sin(latitude) * np.cos(declination) * np.cos(hour_angle)
    up = np.sin(latitude) * np.sin(declination) + np.cos(latitude) * np.cos(declination) * np.cos(hour_angle)
    return east, north, up


class Terrain:
    def __init__(self, dem, latitude, longitude):
        self.dem = dem.astype(np.float32) / 1000
        self.latitude = latitude
        self.longitude = longitude
        self.grid = np.indices(SHAPE, dtype=np.float32)
        dy, dx = np.gradient(gaussian_filter(self.dem, 1.2), 3.)
        self.slope = np.stack((dx, dy), axis=-1)
        dy, dx = np.gradient(gaussian_filter(self.dem, 3.4), 3.)
        self.broad_slope = np.stack((dx, dy), axis=-1)
        self.position = self.dem - gaussian_filter(self.dem, 3.6)
        self.position_regional = self.dem - gaussian_filter(self.dem, 8)
        self.roughness = np.sqrt(np.maximum(gaussian_filter(self.dem ** 2, 2.2)
                                           - gaussian_filter(self.dem, 2.2) ** 2, 0))
        self.horizon = self.make_horizon()

    def make_horizon(self):
        angles = np.arange(24) * (2 * np.pi / 24)
        output = []
        for theta in angles:
            sin, cos = np.sin(theta), np.cos(theta)
            slopes = []
            for step in STEPS:
                positions = self.grid + np.array([[sin], [cos]], dtype=np.float32)[..., None] * step
                height = map_coordinates(self.dem, positions, order=1, mode="nearest")
                slopes.append((height - self.dem) / (step * 3))
            output.append(np.maximum.reduce(slopes))
        return np.stack(output).astype(np.float32)

    def exposure(self, east, north):
        angle = (np.arctan2(north, east) * (24 / (2 * np.pi))) % 24
        lo = np.floor(angle).astype(np.int32).clip(0, 23)
        frac = angle - lo
        iy, ix = self.grid.astype(np.intp)
        first = self.horizon[lo, iy, ix]
        second = self.horizon[(lo + 1) % 24, iy, ix]
        return ((1 - frac) * first + frac * second).astype(np.float32)


class Predictors:
    def __init__(self, directory):
        with (
            np.load(directory / "train.npz", allow_pickle=False) as train,
            np.load(directory / "test.npz", allow_pickle=False) as test,
        ):
            text_times = np.r_[train["times"], test["times"]].astype(str)
            self.truth = train["Y"].astype(np.float32)
            self.gfs = np.concatenate((train["X"], test["X"])).astype(np.float32)
        self.stamps = text_times
        iso = [f"{t[:4]}-{t[4:6]}-{t[6:8]}T{t[8:10]}" for t in text_times]
        dates = np.array(iso, dtype="datetime64[h]")
        self.times = dates.astype(np.int64)
        self.hours = self.times % 24
        self.doy = (dates.astype("datetime64[D]") - dates.astype("datetime64[Y]")).astype(int) + 1
        with np.load(directory / "static.npz", allow_pickle=False) as static:
            self.terrain = Terrain(static["dem"], static["wrf_lats"].mean(), static["wrf_lons"].mean())
            coords = []
            for axis in ("lats", "lons"):
                src = static[f"gfs_{axis}"]
                order = np.argsort(src)
                coords.append(np.interp(static[f"wrf_{axis}"], src[order], order))
        mesh = np.stack(np.meshgrid(*coords, indexing="ij"))
        self.projected = np.stack([
            np.stack([map_coordinates(snapshot[:, :, v], mesh, order=1, mode="nearest")
                      for v in range(4)], axis=-1) for snapshot in self.gfs
        ])

    def same_cycle(self, rows, offset):
        t = self.times[rows]
        proposed = t + offset
        requested = np.where(t // 24 == proposed // 24, proposed, t)
        return lookup(self.times, requested, rows)

    def pack(self, rows, forecast):
        forecast = forecast.reshape(-1, *SHAPE, 4).astype(np.float32)
        hour = self.hours[rows][:, None, None]
        day = self.doy[rows][:, None, None]
        terrain = self.terrain
        current = self.projected[rows]
        previous = self.projected[self.same_cycle(rows, -3)]
        following = self.projected[self.same_cycle(rows, 3)]
        start = self.projected[self.same_cycle(rows, -hour.flatten())]
        base_low = smooth(forecast, 3.2)
        base_detail = (forecast - base_low) / SCALE
        driver = .7 * current[..., 2:] + .3 * start[..., 2:]
        speed = np.linalg.norm(driver, axis=-1)
        base_speed = np.linalg.norm(base_low[..., 2:], axis=-1)
        denominator = np.maximum(speed, .30)
        east = driver[..., 0] / denominator
        north = driver[..., 1] / denominator
        axis = np.stack((east, north), axis=-1)
        axis[..., 0] = np.where(speed < .30, 1., axis[..., 0])
        axis[..., 1] = np.where(speed < .30, 0., axis[..., 1])
        cross = np.stack((-axis[..., 1], axis[..., 0]), axis=-1)
        along_slope = np.sum(terrain.slope * axis, axis=-1)
        across_slope = np.sum(terrain.slope * cross, axis=-1)
        along_broad = np.sum(terrain.broad_slope * axis, axis=-1)
        upwind = terrain.exposure(-east, -north)
        downwind = terrain.exposure(east, north)
        sun_e, sun_n, sun_z = solar_axis(day, hour, terrain.latitude, terrain.longitude)
        sun_h = np.hypot(sun_e, sun_n).clip(.05)
        shadow = terrain.exposure(sun_e / sun_h, sun_n / sun_h)
        sunlight = (sun_z - sun_e * terrain.slope[..., 0] - sun_n * terrain.slope[..., 1]).clip(0, 1)
        sunlight *= (sun_z / sun_h > shadow)
        vent = np.clip(speed / 3, 0, 2)
        valley = np.maximum(-terrain.position, 0)
        dry = current[..., 1] - dewpoint(current[..., 0], current[..., 1])
        base_dry = forecast[..., 1] - dewpoint(forecast[..., 0], forecast[..., 1])
        dtemp = (following[..., 1] - previous[..., 1]) / 3
        heat = (current[..., 1] - start[..., 1]) / 5
        moist = (current[..., 0] - start[..., 0]) / 20
        g_grad_t = np.gradient(current[..., 1], 3., axis=(1, 2))
        thermal_gradient = (g_grad_t[1] * east + g_grad_t[0] * north) * 10
        g_grad_u = np.gradient(current[..., 2], 3., axis=(1, 2))
        g_grad_v = np.gradient(current[..., 3], 3., axis=(1, 2))
        divergence = 8 * (g_grad_u[1] + g_grad_v[0])
        vorticity = 8 * (g_grad_v[1] - g_grad_u[0])
        low_gfs = smooth(current[..., 2:], 5)
        phases = (np.sin((hour - 12) * np.pi / 12), np.cos((hour - 12) * np.pi / 12))
        theta = np.arctan2(terrain.broad_slope[..., 1], terrain.broad_slope[..., 0])
        uphill = np.stack((np.cos(theta), np.sin(theta)), axis=-1)
        a = lambda x: np.sum(x * axis, axis=-1)
        b = lambda x: np.sum(x * cross, axis=-1)
        p = lambda x: np.broadcast_to(x, current.shape[:-1])
        delta = (current - forecast) / SCALE
        projections = [
            np.ones_like(speed), *phases, (day - 130) / 50, sunlight, dry / 7 - .7,
            (base_dry - dry) / 7, dtemp, heat, moist, thermal_gradient, divergence, vorticity,
            (speed - 2.5) / 2, (base_speed - 2.5) / 2, east, north,
            a(forecast[..., 2:]) / 3, b(forecast[..., 2:]) / 3,
            a(low_gfs) / 3, b(low_gfs) / 3,
            delta[..., 0], delta[..., 1], a(delta[..., 2:]), b(delta[..., 2:]),
            base_detail[..., 0], base_detail[..., 1], a(base_detail[..., 2:]), b(base_detail[..., 2:]),
            (terrain.dem - 3.4) / 1.5, terrain.position * 2, terrain.position_regional,
            terrain.roughness * 3, valley * (1 - sun_z.clip(0, 1)) / (.4 + vent),
            5 * along_slope, 5 * across_slope, 6 * along_broad, 6 * upwind, 6 * downwind,
            5 * upwind * vent, 5 * across_slope * vent,
            sunlight * valley * 3, sunlight * along_broad * 6,
            (driver[..., 0] * uphill[..., 0] + driver[..., 1] * uphill[..., 1]) / 2.5,
            (following[..., 2] - previous[..., 2]) / 2., (following[..., 3] - previous[..., 3]) / 2.,
            (current[..., 0] - 75.) / 20, (current[..., 1] - 283.) / 6,
            delta[..., 2], delta[..., 3], base_detail[..., 2], base_detail[..., 3],
            3 * terrain.slope[..., 0], 3 * terrain.slope[..., 1],
        ]
        x = np.stack([p(z) for z in projections], axis=-1).astype(np.float32).clip(-5, 5)
        return x, axis.astype(np.float32)


def rotate(values, axis, undo=False):
    east, north = np.moveaxis(axis, -1, 0)
    u, v = np.moveaxis(values, -1, 0)
    if undo:
        return np.stack((east * u - north * v, north * u + east * v), axis=-1)
    return np.stack((east * u + north * v, east * v - north * u), axis=-1)


def phase_weights(hours):
    z = np.exp(-.5 * ((hours[:, None] - np.array([0, 6.5, 14, 21])) / 3.1) ** 2)
    z[hours == 0] = (1, 0, 0, 0)
    return (z / z.sum(axis=1, keepdims=True)).astype(np.float32)


def summarize(data, rows, base):
    x, axis = data.pack(rows, base)
    goal = (data.truth[rows] - base) / SCALE
    y = np.concatenate((goal, rotate(goal[..., 2:], axis)), axis=-1)
    features = x.reshape(len(rows), -1, x.shape[-1])
    truth = y.reshape(len(rows), -1, y.shape[-1])
    # Cada hora representa el dominio completo. Su matriz evita guardar todos los píxeles.
    g = features.transpose(0, 2, 1) @ features / features.shape[1]
    b = features.transpose(0, 2, 1) @ truth / features.shape[1]
    return g, b


def fit_coefficients(data, history, test_start, params):
    indices = np.concatenate([q for q, _, _ in history])
    valid = data.times[indices] < test_start - 23
    indices = indices[valid]
    gram = np.concatenate([g for _, g, _ in history])[valid].astype(np.float64)
    rhs = np.concatenate([b for _, _, b in history])[valid].astype(np.float64)
    weight = np.exp2((data.times[indices] - data.times[indices].max()) / (24 * params.days))
    if params.quarter:
        weight = weight[:, None] * phase_weights(data.hours[indices])
    else:
        weight = weight[:, None]
    weight /= weight.sum(0)
    normal = np.einsum("nt,nij->tij", weight, gram)
    observed = np.einsum("nt,nij->tij", weight, rhs)
    penalty = params.penalty * np.eye(normal.shape[-1])
    coeff = np.linalg.solve(normal + penalty, observed)
    return coeff.astype(np.float32)


def prediction(x, axis, phase, coefficients, angle):
    if len(coefficients) == 1:
        solved = x @ coefficients[0]
    else:
        per_time = phase @ coefficients.reshape(len(coefficients), -1)
        per_time = per_time.reshape(len(phase), coefficients.shape[1], coefficients.shape[2])
        solved = np.einsum("nyxi,nij->nyxj", x, per_time, optimize=True)
    wind = (1 - angle) * solved[..., 2:4] + angle * rotate(solved[..., 4:], axis, undo=True)
    return np.concatenate((solved[..., :2], wind), axis=-1) * SCALE


def valley_geometry(dem):
    sy, sx = np.gradient(gaussian_filter(dem, 1.4))
    xx = gaussian_filter(sx * sx, 3.2)
    yy = gaussian_filter(sy * sy, 3.2)
    xy = gaussian_filter(sx * sy, 3.2)
    angle = .5 * np.arctan2(2 * xy, xx - yy)
    normal = np.stack((np.cos(angle), np.sin(angle)), axis=-1)
    coherence = (np.hypot(xx - yy, 2 * xy) / np.maximum(xx + yy, .0005)).clip(0, 1)
    tpi = dem - gaussian_filter(dem, 4.5)
    valley = ((.20 - tpi) / .75).clip(0, 1)
    return normal, coherence, valley


def terrain_terms(data, rows, baseline, wind_mode=False):
    original = baseline / REF
    low = smooth(original, 3)
    stamps = data.times[rows]
    hour = data.hours[rows]
    default = np.arange(len(stamps))
    before = lookup(stamps, stamps - 3, default)
    after = lookup(stamps, stamps + 3, default)
    before = np.where((stamps[before] // 24 == stamps // 24) & (hour[before] > 0), before, default)
    after = np.where(stamps[after] // 24 == stamps // 24, after, default)
    delta = .5 * (low[after] - low[before])
    flexion = .5 * (low[after] + low[before]) - low
    y, x = np.gradient(low, 3, axis=(1, 2))
    x *= 8
    y *= 8
    alt = np.tanh((data.terrain.dem - 3.5) / .9)[None, :, :, None]
    daylight = (.5 + .5 * np.cos((hour - 21) * np.pi / 12))[:, None, None, None]
    east = np.tanh(low[..., 2:3] * 1.5)
    north = np.tanh(low[..., 3:4] * 1.5)
    adv = x * east + y * north
    detail = original - low
    terms = [delta, flexion, delta * alt, delta * daylight, x, y, x * alt, y * alt,
             adv, adv * daylight, detail, detail * daylight]
    if wind_mode:
        normal, coherence, valley = valley_geometry(data.terrain.dem)
        tangent = np.stack((-normal[..., 1], normal[..., 0]), axis=-1)
        vector = baseline[..., 2:]
        wind_detail = (original - low)[..., 2:] * REF[2:]
        gfs = data.projected[rows, :, :, 2:]
        strength = (coherence * valley)[None, :, :, None]
        around = (np.sum(vector * normal, axis=-1, keepdims=True) * normal * strength)
        along = np.sum(wind_detail * tangent, axis=-1, keepdims=True) * tangent * strength
        background = np.sum((gfs - vector) * normal, axis=-1, keepdims=True) * normal * strength
        gfs_flow = np.linalg.norm(gfs, axis=-1, keepdims=True).clip(0, 5) / 3
        terms += [zero_thermo(delta, field / REF[2:]) for field in
                  [around, along, background, background * daylight, around * gfs_flow]]
    design = np.stack(terms, axis=-1).astype(np.float32)
    design[hour == 0] = 0.
    return design


def zero_thermo(template, wind):
    return np.concatenate((np.zeros_like(template[..., :2]), wind), axis=-1)


def compressed(geometry, error):
    x = geometry.reshape(-1, 4, geometry.shape[-1]).transpose(1, 0, 2)
    r = (error / REF).reshape(-1, 4).T
    cov = np.matmul(x.transpose(0, 2, 1), x) / x.shape[1]
    cross = np.einsum("vnk,vn->vk", x, r) / x.shape[1]
    return cov, cross


def estimate(previous, penalty, days):
    weight = np.exp2((np.array([p[0] for p in previous]) - previous[-1][0]) / (24 * days))
    gram = np.average([p[1] for p in previous], axis=0, weights=weight)
    rhs = np.average([p[2] for p in previous], axis=0, weights=weight)
    return np.linalg.solve(gram + penalty * np.eye(rhs.shape[-1]), rhs[..., None])[..., 0].astype(np.float32)


def vector_update(design, coeff):
    return np.einsum("nhwvk,vk->nhwv", design, coeff, optimize=True) * REF



BASE_FILENAME = "submission_pucp_ajuste_fino.csv"
OUT_FILENAME = "submission_pucp_valles_exposicion.csv"
COMPETITION = "hackathon-ia-pucp-2026"
OFFICIAL_FILES = ("train.npz", "test.npz", "static.npz", "sample_submission.csv")
COLUMNS = ["id", "RH", "T", "U", "V"]
HISTORY_CUTS = {
    "marzo_abril": ("2024032700", "2024041000"),
    "abril": ("2024041000", "2024042400"),
    "abril_extra": ("2024042400", "2024050100"),
    "mayo1": ("2024050100", "2024051600"),
    "mayo": ("2024051600", "2024060100"),
    "junio1": ("2024060100", "2024061600"),
    "junio": ("2024061600", "2024070100"),
}


def data_folders(path):
    roots = [path] if path else [Path("/content/data"), Path("data"), Path("tmp/datos_oficiales"),
                                 Path.cwd(), Path("/content"), Path("/kaggle/input/competitions") / COMPETITION,
                                 Path("/kaggle/input") / COMPETITION]
    roots = list(dict.fromkeys(directory.resolve() for directory in roots if directory.is_dir()))
    seen = set()
    for depth in range(3):
        for directory in roots:
            if directory not in seen:
                seen.add(directory)
                yield directory
        if depth == 2:
            break
        roots = [item for directory in roots for item in sorted(directory.iterdir())
                 if item.is_dir() and not item.is_symlink()
                 and not item.name.startswith(".") and item.name != "drive"]


def download_official_data():
    if importlib.util.find_spec("kagglehub") is None:
        subprocess.check_call([sys.executable, "-m", "pip", "install", "--quiet", "kagglehub"])
    import kagglehub

    print(f"Buscando los datos oficiales en Kaggle ({COMPETITION})...", flush=True)
    try:
        downloaded = Path(kagglehub.competition_download(COMPETITION))
    except Exception as exc:
        raise RuntimeError(
            "Kaggle no pudo entregar los datos oficiales. Verifica que tu cuenta haya aceptado las reglas "
            "de la competencia y que Colab tenga acceso al secreto KAGGLE_API_TOKEN. "
            "También puedes indicar un ZIP local con --datos."
        ) from exc
    for directory in data_folders(downloaded):
        if all((directory / name).is_file() for name in OFFICIAL_FILES):
            return directory
    raise FileNotFoundError(f"La descarga en {downloaded} no contiene {', '.join(OFFICIAL_FILES)}.")


@contextmanager
def choose_data(path):
    if path and not path.exists():
        raise FileNotFoundError(f"La ruta de --datos no existe: {path}")
    folders = []
    for directory in data_folders(path):
        folders.append(directory)
        if all((directory / name).is_file() for name in OFFICIAL_FILES):
            yield directory, directory
            return

    if path and path.is_file():
        archives = [path]
    else:
        archives = (file for directory in folders for file in sorted(directory.glob("*.zip")))
    expected = {*OFFICIAL_FILES, BASE_FILENAME}
    for archive in archives:
        try:
            zipped = ZipFile(archive)
        except BadZipFile:
            if path and path.is_file():
                raise ValueError(f"El archivo de --datos no es un ZIP válido: {archive}") from None
            continue
        with zipped:
            members = defaultdict(list)
            for item in zipped.infolist():
                name = item.filename.replace("\\", "/").rsplit("/", 1)[-1]
                if not item.is_dir() and name in expected:
                    members[name].append(item)
            if not all(len(members[name]) == 1 for name in OFFICIAL_FILES):
                continue
            with TemporaryDirectory(prefix="pucp_datos_") as temporary:
                directory = Path(temporary)
                for name, matches in members.items():
                    if len(matches) == 1:
                        with zipped.open(matches[0]) as source, (directory / name).open("wb") as result:
                            shutil.copyfileobj(source, result)
                print(f"Datos oficiales extraídos de {archive}", flush=True)
                yield directory, archive.parent
                return

    if path is None:
        directory = download_official_data()
        yield directory, directory
        return

    missing = ", ".join(OFFICIAL_FILES)
    if folders:
        closest = max(folders, key=lambda folder: sum((folder / name).is_file() for name in OFFICIAL_FILES))
        absent = [name for name in OFFICIAL_FILES if not (closest / name).is_file()]
        if len(absent) < len(OFFICIAL_FILES):
            missing = ", ".join(absent)
            raise FileNotFoundError(f"Faltan {missing} en {closest}. Completa esa carpeta o indica el ZIP oficial en --datos.")
    raise FileNotFoundError(f"No se encontraron los datos oficiales ({missing}). "
                            "Sube el ZIP a /content o indica la ruta de los datos con --datos.")


def choose_base(path, directory, nearby):
    options = [path] if path else [directory / BASE_FILENAME, nearby / BASE_FILENAME,
                                   Path.cwd() / BASE_FILENAME, Path("/content") / BASE_FILENAME,
                                   Path("/content/data") / BASE_FILENAME, Path("data") / BASE_FILENAME,
                                   Path("output/pucp_regimen_relieve") / BASE_FILENAME]
    for file in options:
        if file.is_file():
            return file
    raise FileNotFoundError(f"Sube {BASE_FILENAME} a /content o indica su ruta con --base.")


def load_template(data, directory, base_path):
    template = pd.read_csv(directory / "sample_submission.csv", dtype={"id": str})
    base_frame = pd.read_csv(base_path, dtype={"id": str})
    if list(template) != COLUMNS or list(base_frame) != COLUMNS or len(template) != 646800:
        raise ValueError("CSV inválido. Se esperan 646 800 IDs y columnas id,RH,T,U,V.")
    if not template.id.is_unique or not base_frame.id.is_unique:
        raise ValueError("Hay IDs duplicados.")
    if len(base_frame) != len(template) or not template.id.isin(base_frame.id).all():
        raise ValueError("El CSV anterior debe cubrir exactamente los IDs de la plantilla.")
    if not template.id.str.fullmatch(r"\d{10}_\d{2}_\d{2}").all():
        raise ValueError("Hay IDs de la plantilla con formato inesperado.")
    parts = template.id.str.split("_", expand=True)
    row_idx = parts[1].to_numpy(dtype=np.int64)
    col_idx = parts[2].to_numpy(dtype=np.int64)
    test_stamps = pd.Index(data.stamps[len(data.truth):])
    all_times = test_stamps.get_indexer(parts[0])
    if np.any(all_times < 0):
        raise ValueError("La plantilla contiene horas que faltan en test.npz.")
    requested, inverse = np.unique(all_times, return_inverse=True)
    linear = np.ravel_multi_index((inverse, row_idx, col_idx), (len(requested), *SHAPE))
    if len(requested) != 264 or len(np.unique(linear)) != len(template):
        raise ValueError("Se esperaban exactamente 264 mallas WRF completas y sin duplicados.")
    rows = requested + len(data.truth)
    if np.any(data.hours[rows] % 3 != 0):
        raise ValueError("La plantilla contiene una hora UTC fuera del ciclo trihorario.")
    previous = base_frame.set_index("id").loc[template.id, COLUMNS[1:]].to_numpy(dtype=np.float32)
    if not np.isfinite(previous).all() or np.any((previous[:, 0] < 0) | (previous[:, 0] > 100)):
        raise ValueError("Predicciones anteriores no válidas.")
    anchor = np.empty((len(rows), *SHAPE, 4), dtype=np.float32)
    anchor[inverse, row_idx, col_idx] = previous
    return template, rows, anchor, (inverse, row_idx, col_idx)


def recalculate(directory, data, cutoff):
    geo = []
    physical = []
    seen = set()
    for cut, (start, end) in HISTORY_CUTS.items():
        with np.load(directory / f"base50276_{cut}.npz", allow_pickle=False) as stored:
            q = stored["query"]
            anchor = stored["pred"].reshape(-1, *SHAPE, 4).astype(np.float32)
        if q.ndim != 1 or len(q) != len(anchor) or not np.issubdtype(q.dtype, np.integer):
            raise ValueError(f"Forma incompatible en el historial {cut}.")
        if (q < 0).any() or (q >= len(data.truth)).any() or np.any(np.diff(q) <= 0) or seen.intersection(q):
            raise ValueError(f"Los índices del historial {cut} están repetidos o no pertenecen a train.npz.")
        if not np.all((data.stamps[q] >= start) & (data.stamps[q] < end) & (data.hours[q] % 3 == 0)):
            raise ValueError(f"Fechas incompatibles con el corte {cut}.")
        seen.update(q.tolist())
        allowed = data.times[q] < cutoff - 23
        if allowed.any():
            ids, base = q[allowed], anchor[allowed]
            geometry = terrain_terms(data, ids, base, wind_mode=True)
            gram, rhs = compressed(geometry, data.truth[ids] - base)
            geo.append((data.times[ids].mean(), gram, rhs))
            physical.append((ids, *summarize(data, ids, base)))
    if len(geo) < 2:
        raise ValueError("El ajuste requiere al menos dos cortes históricos fuera de muestra.")
    b_geo = estimate(geo, .006, 1000)
    config = Calibration("por_fase", True, 55, .12, None, .75)
    b_phys = fit_coefficients(data, physical, cutoff, config)
    return b_geo, b_phys


def forecast_candidate(data, rows, base, geometry_coeff, physical_coeff):
    geometry = vector_update(terrain_terms(data, rows, base, wind_mode=True), geometry_coeff)
    fields, wind_axis = data.pack(rows, base)
    phases = phase_weights(data.hours[rows])
    physical = prediction(fields, wind_axis, phases, physical_coeff, .75)
    physical[data.hours[rows] == 0] = 0
    adjusted = base + DYN_WEIGHT * geometry + PHYS_WEIGHT * physical
    adjusted[..., 0].clip(0, 100, out=adjusted[..., 0])
    return adjusted


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--datos", type=Path, help="Carpeta o ZIP de los datos oficiales.")
    parser.add_argument("--base", type=Path, help="CSV de la versión de 0.50276.")
    parser.add_argument("--salida", type=Path, default=Path(OUT_FILENAME))
    parser.add_argument("--historial-oof", type=Path, help="Reajusta con predicciones históricas fuera de muestra.")
    args = parser.parse_args(argv)
    with choose_data(args.datos) as (directory, nearby), threadpool_limits(limits=4, user_api="blas"):
        base_file = choose_base(args.base, directory, nearby)
        if args.salida.resolve() == base_file.resolve():
            raise ValueError("Usa nombres distintos para el CSV anterior y el CSV nuevo.")
        data = Predictors(directory)
        template, rows, base, points = load_template(data, directory, base_file)
        coeff = (GEO_COEFFICIENTS, PHYS_COEFFICIENTS)
        if args.historial_oof is not None:
            coeff = recalculate(args.historial_oof, data, data.times[rows].min())
        candidate = forecast_candidate(data, rows, base, *coeff)
    values = candidate[points]
    if values.shape != (646800, 4) or not np.isfinite(values).all():
        raise ValueError("El resultado no cumple el tamaño o contiene valores no finitos.")
    template[COLUMNS[1:]] = values
    args.salida.parent.mkdir(parents=True, exist_ok=True)
    incomplete = args.salida.with_suffix(args.salida.suffix + ".tmp")
    template.to_csv(incomplete, index=False, float_format="%.4f", lineterminator="\n")
    incomplete.replace(args.salida)
    print(f"CSV de Kaggle: {args.salida.resolve()} | {len(template):,} filas")


'''

"""Ajuste multivariable de trayectorias WRF con confianza dependiente del horizonte."""

import numpy as np
from scipy.linalg import cho_factor, cho_solve


def block_tridiagonal(operations, rhs, off_diagonal):
    factors = []
    values = []
    for i, (a, b) in enumerate(zip(operations, rhs)):
        if i:
            a = a - off_diagonal[i-1].T @ factors[-1]
            b = b - off_diagonal[i-1].T @ values[-1]
        factor = cho_factor(a, check_finite=False, overwrite_a=True)
        values.append(cho_solve(factor, b, check_finite=False))
        if i < len(off_diagonal):
            factors.append(cho_solve(factor, off_diagonal[i], check_finite=False))
    output = values.copy()
    for i in range(len(values)-2, -1, -1):
        output[i] -= factors[i] @ output[i+1]
    return np.asarray(output)


def constrained_trajectory(data, query, latent, dynamic, intensity, anisotropic):
    times = data.elapsed[query]
    h = data.hours[query]
    length = latent.shape[1]
    rank = length // 4
    predicted = latent.copy()
    h_weights = np.array([7.0, 1.7, 1.32, 1.28, 1.16, 1.4, .95, .78], dtype=np.float32)
    mode = np.tile(np.linspace(.82, 1.33, rank, dtype=np.float32), 4)
    physics = data.x[query, 5:13, 3:10, 2:].mean((1, 2))
    gust = np.hypot(physics[:, 0], physics[:, 1])
    for day in np.unique(times // 24):
        wi = np.flatnonzero(times // 24 == day)
        precision = np.tile(mode, (len(wi), 1))
        if anisotropic:
            precision *= h_weights[h[wi] // 3, None]
            precision[:, 2*rank:] *= ((2.1 + gust[wi]) / 3.4).clip(.66, 1.5)[:, None] ** -.45
        else:
            precision[h[wi] == 0] *= 7.
        diag = [np.diag(p) for p in precision]
        response = (latent[wi] * precision).copy()
        lower = [np.zeros((length, length), np.float32) for _ in range(max(0, len(wi)-1))]
        for i, current in enumerate(wi[1:], 1):
            if times[current] - times[wi[i-1]] != 3:
                continue
            trans, off, inv_noise = dynamic[h[current]]
            inv = inv_noise * intensity
            if anisotropic:
                # En flujos poco persistentes se confía menos en una transición lineal.
                inv = inv / (1. + .32 * abs(float(gust[current]-gust[wi[i-1]])))
            adjoint = trans.T * inv
            diag[i-1] += adjoint @ trans
            diag[i].flat[::length+1] += inv
            lower[i-1] -= adjoint
            response[i-1] -= adjoint @ off[current]
            response[i] += inv * off[current]
        predicted[wi] = block_tridiagonal(diag, response, lower)
    return predicted


FINAL_STATES = {
    "estado_meteo": (32, .93, .23, .22, 39., "dia", True),
    "estado_persistente": (32, .54, .34, .16, 46., "dia", True),
    "estado_amplio": (48, .78, .32, .21, 38., "dia", True),
    "estado_control": (32, .93, .23, .22, 39., "dia", False),
}


def dynamic_final(core, data, fit, query, base, configurations):
    rank_max = max(setting[0] for setting in configurations.values())
    climate, error, full_basis = core.sparse_basis(data, fit, rank_max)
    actual = base / core.REF_NUM - climate[data.hours[query]]
    rows = np.r_[fit, query]
    maps = {}
    cached = {}
    for name, (rank, scale, reg, pers, days, mode, hetero) in configurations.items():
        key = (rank, reg, pers, days, mode)
        if key not in cached:
            basis = full_basis[..., :rank]
            w = data.weights(fit, days, .68)
            train_signal = np.einsum("npv,vpr->nvr", error, basis)
            std = np.sqrt(np.average(train_signal ** 2, axis=0, weights=w)).clip(.25)
            y = (train_signal / std).reshape(len(fit), -1)
            start = (np.einsum("npv,vpr->nvr", actual, basis) / std).reshape(len(query), -1)
            drivers = core.state_input(data, rows, fit, w, mode)
            ts = core.transitions(data, fit, query, y, drivers, w, reg, pers)
            cached[key] = basis, std, start, ts
        basis, std, start, ts = cached[key]
        adjust = constrained_trajectory(data, query, start, ts, scale, hetero) - start
        pred = base + np.einsum("nvr,vpr->npv", adjust.reshape(len(query), 4, rank) * std, basis) * core.REF_NUM
        pred[..., 0].clip(0, 100, out=pred[..., 0])
        maps[name] = pred
    return maps


SELECTED_STATES = FINAL_STATES
SELECTED_STATE = 'estado_persistente'
HUMIDITY_BLEND, WIND_BLEND = (0.42, 0.3)
PRESERVE_MIDNIGHT_RH = False


def final_adjustment(core, data, fit, query, anchor):
    print("Ajuste final | Trayectoria multivariable con incertidumbre por horizonte", flush=True)
    projected = dynamic_final(core, data, fit, query, anchor, SELECTED_STATES)[SELECTED_STATE]
    h = data.hours[query]
    updated = anchor.copy()
    humidity = h > 0 if PRESERVE_MIDNIGHT_RH else np.ones(len(h), dtype=bool)
    late = h >= 18
    updated[humidity, :, 0] += HUMIDITY_BLEND * (projected[humidity, :, 0] - anchor[humidity, :, 0])
    updated[late, :, 2:] += WIND_BLEND * (projected[late, :, 2:] - anchor[late, :, 2:])
    updated[..., 0].clip(0, 100, out=updated[..., 0])
    return updated


def module_from_source(name, source):
    import types

    module = types.ModuleType(name)
    sys.modules[name] = module
    exec(compile(source, name, "exec"), module.__dict__)
    return module


def round_submission_maps(values):
    # Respeta la precisión de los CSV intermedios originales, trabajando en memoria.
    return np.round(values.astype(np.float64), 4).astype(np.float32)


def train_reference(core, folder, threads):
    core.HILOS_CPU = threads
    core.configure(folder, threads)
    data = core.WeatherData(folder)
    template, ids, inverse, row, col = core.read_template(folder)
    fit = np.arange(len(data.y), dtype=np.int64)
    query = ids.numpy()
    history = []
    cache = {}
    for name, start, stop, alpha in core.CUTS:
        earlier = core.cutoff_rows(data, start)
        block = core.intervalo_nuevo(data, start, stop)
        print(f"Ajuste de referencias temporales | {name}", flush=True)
        previous = core.referencia_nueva(earlier, block, alpha, cache)
        history.append((start, block, previous))
    print(f"Entrenamiento final | {len(fit)} horas | {len(query)} horas de inferencia", flush=True)
    physical = core.referencia_nueva(fit, query, 1.60, cache)
    archive = core.nuevo_ensamble(data, fit, query, physical, history)
    daily = core.predictor_del_ciclo(data, fit, query, archive)
    fine = core.modelo_regimen_relieve(data, fit, query, round_submission_maps(daily))
    return data, fit, query, template, inverse, row, col, physical, round_submission_maps(fine)


def apply_valles(valles, folder, query, fine):
    model_data = valles.Predictors(folder)
    anchor = fine.reshape(-1, 70, 35, 4)
    maps = valles.forecast_candidate(model_data, query, anchor,
                                     valles.GEO_COEFFICIENTS, valles.PHYS_COEFFICIENTS)
    return maps.reshape(len(query), 2450, 4)


def save_configuration(valles, weights_dir):
    import json

    params = {
        "valles_exposicion": {
            "coeficientes_geometria": valles.GEO_COEFFICIENTS.tolist(),
            "coeficientes_exposicion": valles.PHYS_COEFFICIENTS.tolist(),
            "peso_dinamica": float(valles.DYN_WEIGHT),
            "pesos_exposicion": valles.PHYS_WEIGHT.tolist(),
        },
        "ultimo_intento": {
            "estado": SELECTED_STATE,
            "parametros_estado": SELECTED_STATES[SELECTED_STATE],
            "mezcla_humedad": HUMIDITY_BLEND,
            "mezcla_viento": WIND_BLEND,
            "conservar_humedad_medianoche": PRESERVE_MIDNIGHT_RH,
        },
    }
    path = weights_dir / "configuracion_ensamble.json"
    path.write_text(json.dumps(params, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def generate_submissions(folder, output, weights_dir, threads):
    core = module_from_source("_pucp_reference", REFERENCE_SOURCE)
    valles = module_from_source("_pucp_valles", VALLEYS_SOURCE)
    weights_dir.mkdir(parents=True, exist_ok=True)

    def save_neural(name, model):
        core.torch.save(model.state_dict(), weights_dir / f"{name}.pt")

    def save_booster(name, booster):
        booster.save_model(str(weights_dir / f"{name}.txt"))

    core.save_neural = save_neural
    core.save_booster = save_booster
    save_configuration(valles, weights_dir)
    with valles.choose_data(folder) as (data_folder, _):
        with valles.threadpool_limits(limits=threads, user_api="blas"):
            d, fit, q, template, inverse, row, col, _, fine = train_reference(core, data_folder, threads)
            anchor = apply_valles(valles, data_folder, q, fine)
            prediction = final_adjustment(core, d, fit, q, anchor)
        core.emitir_csv(template.copy(), anchor, inverse, row, col, output / "submission_pucp_valles_exposicion.csv")
        core.emitir_csv(template, prediction, inverse, row, col, output / "submission.csv")


def main(argv=None):
    parser = argparse.ArgumentParser(description="Reproduce las dos entregas de Sysforce-Astra.")
    parser.add_argument("--datos", type=Path, help="Ruta opcional a la carpeta o ZIP de los datos oficiales.")
    parser.add_argument("--salidas", type=Path, default=Path("."))
    parser.add_argument("--pesos", type=Path, default=Path("models"))
    parser.add_argument("--hilos", type=int, default=max(1, min(4, os.cpu_count() or 1)))
    args = parser.parse_args(argv)
    if args.hilos < 1:
        parser.error("--hilos debe ser mayor o igual a 1.")
    data = args.datos
    if data is None and not Path("data").is_dir() and (Path("..") / "data" / "train.npz").is_file():
        data = Path("..") / "data"
    weights = args.pesos
    if weights == Path("models") and Path.cwd().name == "train" and (Path("..") / "models").is_dir():
        weights = Path("..") / "models"
    generate_submissions(data, args.salidas, weights, args.hilos)


if __name__ == "__main__":
    notebook = Path(sys.argv[0]).stem in {"colab_kernel_launcher", "ipykernel_launcher"} or "__file__" not in globals()
    main([] if notebook else None)
