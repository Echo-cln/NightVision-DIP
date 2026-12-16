"""Measure grayscale PSNR and local-window SSIM against an aligned reference."""
import argparse
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps


def luminance(path: Path) -> np.ndarray:
    with Image.open(path) as image:
        return np.asarray(ImageOps.exif_transpose(image).convert("L"), dtype=np.float64)


def compare(reference: np.ndarray, candidate: np.ndarray) -> tuple[float, float]:
    if reference.shape != candidate.shape:
        raise ValueError("Reference and candidate must have identical aligned dimensions")
    mse = np.mean(np.square(reference - candidate))
    psnr = float("inf") if mse == 0 else float(10 * np.log10(255**2 / mse))

    def smooth(image):
        return cv2.GaussianBlur(image, (11, 11), 1.5)

    mu_ref, mu_candidate = smooth(reference), smooth(candidate)
    variance_ref = smooth(reference**2) - mu_ref**2
    variance_candidate = smooth(candidate**2) - mu_candidate**2
    covariance = smooth(reference * candidate) - mu_ref * mu_candidate
    c1, c2 = (0.01 * 255)**2, (0.03 * 255)**2
    local = ((2 * mu_ref * mu_candidate + c1) * (2 * covariance + c2)
             / ((mu_ref**2 + mu_candidate**2 + c1)
                * (variance_ref + variance_candidate + c2)))
    return psnr, float(local.mean())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("reference", "before", "after"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    ref = luminance(args.reference)
    for label in ("before", "after"):
        psnr, ssim = compare(ref, luminance(getattr(args, label)))
        print(f"{label}: PSNR={psnr:.2f} dB, SSIM={ssim:.4f}")
