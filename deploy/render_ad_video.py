#!/usr/bin/env python3
# ==============================================================================
# RADAR COORDINATOR - GERADOR DE ANÚNCIO PAGO (TELA DIVIDIDA + SEU VÍDEO REAL)
# ==============================================================================
# Transforma qualquer vídeo gravado no celular (ou gerado no Higgsfield) em um
# anúncio vertical 9:16 padrão agência focado em MESCLAGEM MULTI-APP:
#   - Topo (35%): Seu vídeo real falando (com SUA voz preservada)
#   - Base (65%): 4 telas animadas de Mesclagem (Dor -> Mescla iFood+99 -> Lucro/dia -> DM)
#   - Gera link HTTPS direto para baixar no celular e subir no Meta Ads!
#
# Uso na VPS:
#   python3 /root/jarvis_backend/render_ad_video.py /caminho/do/video.mp4
#   python3 /root/jarvis_backend/render_ad_video.py /caminho/do/video.mp4 --publish
#   python3 /root/jarvis_backend/render_ad_video.py --url "https://..."
# ==============================================================================

import argparse
import json
import os
import sys
import tempfile
import urllib.request

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
if BASE_DIR not in sys.path:
    sys.path.insert(0, BASE_DIR)

from auto_reels_factory import (
    create_and_publish_reels,
    find_top_media_sources,
    render_reels_video,
)


def _download_if_url(source: str, temp_dir: str) -> str:
    if source.startswith(("http://", "https://")):
        dest = os.path.join(temp_dir, "influencer_download.mp4")
        print(f"⬇️ Baixando vídeo do influencer: {source}")
        urllib.request.urlretrieve(source, dest)
        return dest
    return source


def main() -> None:
    parser = argparse.ArgumentParser(description="Radar Coordinator - Criador de Anúncio Tela Dividida (Mesclagem)")
    parser.add_argument("video", nargs="?", default="", help="Caminho local ou URL do vídeo .mp4 do influencer")
    parser.add_argument("--pillar", default="MESCLAGEM_IFOOD_99", help="Tema dos cards de Mesclagem")
    parser.add_argument("--dub", action="store_true", help="Usa narração neural + legendas em vez do áudio original do vídeo")
    parser.add_argument("--publish", action="store_true", help="Também publica automaticamente no Instagram Reels e Facebook")
    args = parser.parse_args()

    tmp_dir = tempfile.mkdtemp(prefix="radar_ad_")
    video_path = args.video.strip()

    if not video_path:
        inf_vids, _ = find_top_media_sources()
        if inf_vids:
            video_path = max(inf_vids, key=os.path.getmtime)
            print(f"🎬 Usando vídeo mais recente encontrado em assets/influencers/: {video_path}")
        else:
            print("ℹ️ Nenhum vídeo próprio informado — gerando com o apresentador padrão da fábrica...")
            video_path = ""
    else:
        video_path = _download_if_url(video_path, tmp_dir)
        if not os.path.isfile(video_path):
            print(f"❌ Arquivo não encontrado: {video_path}")
            sys.exit(1)

    keep_audio = bool(video_path) and (not args.dub)

    if args.publish:
        res = create_and_publish_reels(
            pillar=args.pillar,
            channel="BOTH",
            auto_publish=True,
            influencer_video=video_path or None,
            keep_influencer_audio=keep_audio,
        )
    else:
        res = render_reels_video(
            pillar=args.pillar,
            influencer_video=video_path or None,
            keep_influencer_audio=keep_audio,
            output_prefix="ad_mesclagem",
        )

    print(json.dumps(res, ensure_ascii=False, indent=2))
    if not res.get("success"):
        sys.exit(1)

    media_url = res.get("media_url") or (res.get("render") or {}).get("media_url", "")
    print("\n==================================================================")
    print("🚀 ANÚNCIO TELA DIVIDIDA (MESCLAGEM) PRONTO!")
    print(f"👉 Link direto para assistir/baixar no celular: {media_url}")
    print("==================================================================")


if __name__ == "__main__":
    main()
