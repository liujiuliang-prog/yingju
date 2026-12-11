# -*- coding: utf-8 -*-
"""人脸相似度模块：TMDB 头像 → ArcFace 嵌入 → 余弦相似度。

用于平替第一关的"形似"客观判定。基于 insightface buffalo_l。
依赖：pip install insightface（模型首次运行自动下载到 ~/.insightface）。
"""
import os
import cv2
import numpy as np

_APP = None


def _app():
    global _APP
    if _APP is None:
        from insightface.app import FaceAnalysis
        _APP = FaceAnalysis(name='buffalo_l', providers=['CPUExecutionProvider'])
        _APP.prepare(ctx_id=0, det_size=(640, 640))
    return _APP


def embed(path: str):
    """返回归一化人脸嵌入；未检出人脸返回 None。取画面中最大人脸。"""
    img = cv2.imread(path)
    if img is None:
        return None
    faces = _app().get(img)
    if not faces:
        return None
    face = max(faces, key=lambda x: (x.bbox[2]-x.bbox[0]) * (x.bbox[3]-x.bbox[1]))
    return face.normed_embedding


def cosine(e1, e2) -> float:
    """余弦相似度 ×100（0-100 刻度，不同人常见 -5~+30）。"""
    if e1 is None or e2 is None:
        return None
    return float(np.dot(e1, e2)) * 100.0


def build_matrix(image_dir: str):
    """扫描目录下所有 jpg/png，返回 {name: embedding}。name 为去扩展名文件名。"""
    out = {}
    for fn in sorted(os.listdir(image_dir)):
        if fn.lower().endswith(('.jpg', '.jpeg', '.png', '.webp')):
            e = embed(os.path.join(image_dir, fn))
            if e is not None:
                out[os.path.splitext(fn)[0]] = e
    return out
