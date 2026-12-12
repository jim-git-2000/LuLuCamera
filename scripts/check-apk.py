"""校验 Android CI 产物中的运行资源，拒绝夹带参考截图或漏装模型。"""
from hashlib import sha256
from pathlib import Path
import sys
from zipfile import ZipFile


def verify(path: Path, root: Path) -> None:
    sprites = {
        f"assets/characters/{name}.png": root / f"assets/characters/{name}.png"
        for name in ("lulu_a", "lulu_b")
    }
    model = "assets/models/pose_landmarker_lite.task"
    with ZipFile(path) as apk:
        names = apk.namelist()
        actual = sorted(name for name in names if name.startswith("assets/characters/") and not name.endswith("/"))
        if any(n.endswith(("/two_adults.png", "/waving_adult.png")) for n in names):
            raise ValueError("测试样片不得进入安装包")
        if actual != sorted(sprites):
            raise ValueError(f"APK 角色文件不符合白名单：{actual}")
        for key, source in sprites.items():
            if apk.read(key) != source.read_bytes():
                raise ValueError(f"角色包与源文件不一致：{key}")
        if sha256(apk.read(model)).hexdigest() != "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a":
            raise ValueError("人体模型校验失败")
        if not any(n.startswith("lib/arm64-v8a/") and "mediapipe" in n for n in names):
            raise ValueError("缺少 arm64-v8a 人体识别库")
    print(f"{sha256(path.read_bytes()).hexdigest()}  {path.name}")


if __name__ == "__main__":
    verify(Path(sys.argv[1]), Path(__file__).resolve().parents[1])
