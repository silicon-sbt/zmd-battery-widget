# -*- coding: utf-8 -*-
"""把 HarmonyOS Sans SC 完整字体子集化到本项目实际用到的字符。

为什么需要这一步：
  完整简体中文字体每个字重约 8 MB，三个字重进 APK 会到 25 MB，
  直接把安装包从 3.25 MB 撑到几十 MB（本项目刻意把包体做成 3.25 MB）。
  而应用里真正会显示的中文只有下面这批（约 380 字），子集化后每个字重约 120 KB。

用法：
  pip install fonttools
  python tools/subset_fonts.py <完整字体目录> <输出目录>
  （通常由仓库根的 fetch-fonts.ps1 调用）
"""
import os
import sys
from fontTools import subset

# 应用实际显示用到的中文与全角符号，从 res/ 与 java/ 里的字符串字面量中提取。
# 改动界面文案后如果出现「豆腐块」，把缺的字补进这里重新跑一遍即可。
CHARSET = """·—…。「」一上下不与个中为主之也事于云享亮仅从他件任优会估位低余作你使保值做停允充先免兜入全共关其内册写冷冻凑出分切列则删别到制刷刻前剩剪力加务动化半单卡即却去发取受变只可台名后否启周命唤器回因在地型填增处复多失始子字存它完定实容宽寸导小少尚尺局层屏岛工已布帧常并广应底度延开异式弹强当录待心志快忽态性息悬情愈戏或手打执找把拉拔按捕换授排推提插播收改数整文断新方无日时明是显景暂暗更最有服期未末本机权束条来板极析染查标栏样格桌桶检模次止正此段毫求池没法注活测浮消深添清渲游源滚满炭点版状玩现理用电画畅留略白的盖看知示秒称移程稍空窗立竞端算管系紧红约级线组终结络统缓网置耗背能自致节荐获落行补表被要覆见览解触计认记许设识诊话详请读调豁败贴起超跃跳载输达过运近返这进远连适透通遍部都醒里量铺锁键长闭问间阈降限除险集需静面页项预题风首驻高默（），：；？"""

ASCII = "".join(chr(c) for c in range(0x20, 0x7F))
SYMBOLS = "·—…、。「」【】《》：；，！？～%％‰°±×÷→←↑↓•　"
TEXT = ASCII + SYMBOLS + CHARSET

WEIGHTS = [
    ("HarmonyOS_Sans_SC_Regular.ttf", "harmonyos_sans_sc_regular.ttf"),
    ("HarmonyOS_Sans_SC_Medium.ttf", "harmonyos_sans_sc_medium.ttf"),
    ("HarmonyOS_Sans_SC_Bold.ttf", "harmonyos_sans_sc_bold.ttf"),
]


def main():
    if len(sys.argv) != 3:
        print("usage: subset_fonts.py <src-dir> <dst-dir>")
        return 2
    src_dir, dst_dir = sys.argv[1], sys.argv[2]
    os.makedirs(dst_dir, exist_ok=True)
    for src_name, dst_name in WEIGHTS:
        src = os.path.join(src_dir, src_name)
        dst = os.path.join(dst_dir, dst_name)
        if not os.path.exists(src):
            print("missing:", src)
            return 1
        subset.main([
            src,
            "--text=" + TEXT,
            "--output-file=" + dst,
            "--layout-features=*",
            "--no-hinting",
            "--desubroutinize",
            "--drop-tables+=DSIG",
            "--name-IDs=*",
            "--recalc-bounds",
        ])
        print("subset", dst_name, os.path.getsize(dst), "bytes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
