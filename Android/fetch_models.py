"""在 GitHub Actions 或联网电脑执行：下载官方 ONNX 权重，并核验 SHA-256。
不把权重的 Git LFS 指针当真正模型打包；下载失败时禁止生成缺模型的 APK。
"""
import hashlib
from pathlib import Path
from urllib.request import urlopen, Request
import time

ROOT = Path(__file__).resolve().parent / "app/src/main/assets"
BASE = "https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/"
RAW = "https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/"
MODELS = [
    ("face_detection_yunet", "face_detection_yunet_2023mar.onnx",
     "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"),
    ("face_recognition_sface", "face_recognition_sface_2021dec.onnx",
     "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79"),
]
def download(url):
    for attempt in range(3):
        try:
            with urlopen(Request(url, headers={"User-Agent": "STM32-V9-model-fetch"}), timeout=120) as response:
                return response.read()
        except Exception:
            if attempt == 2:
                raise
            time.sleep(2)
def main():
    ROOT.mkdir(parents=True, exist_ok=True)
    for directory, name, expected in MODELS:
        p = ROOT / name
        if not p.exists() or hashlib.sha256(p.read_bytes()).hexdigest() != expected:
            raw = download(BASE + directory + "/" + name)
            actual = hashlib.sha256(raw).hexdigest()
            if actual != expected:
                raise RuntimeError(f"{name}: SHA256 mismatch: {actual}")
            p.write_bytes(raw)
        # 模型的许可证与模型一同收入 APK assets，保留第三方声明。
        license_data = download(RAW + directory + "/LICENSE")
        (ROOT / (directory + "_LICENSE.txt")).write_bytes(license_data)
        print(name, "verified", p.stat().st_size)
if __name__ == "__main__":
    main()
