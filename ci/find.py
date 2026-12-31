"""Cetak titik tengah elemen UI pertama yang teksnya diawali argumen ke-1."""
import sys
import xml.etree.ElementTree as ET
import re

wanted, path = sys.argv[1], sys.argv[2]
try:
    nodes = list(ET.parse(path).iter("node"))
    exact = [n for n in nodes if n.get("text", "") == wanted]
    for node in exact or nodes:
        if node.get("text", "").startswith(wanted):
            a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds")))
            print((a + c) // 2, (b + d) // 2)
            break
except (OSError, ET.ParseError):
    pass
