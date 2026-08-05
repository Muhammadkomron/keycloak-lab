#!/usr/bin/env python3
"""Stand-in for the TFace /verify endpoint, for local testing.

The real service (tface.utc.uz) is only reachable from inside the network, so
local Keycloak points at this instead. It accepts any multipart POST and always
answers with the same shape the real service returns.

Usage:
  python3 scripts/tface_mock.py --pinfl 50905016450010 [--similarity 0.9] [--port 9000]

Then point Keycloak at it (docker-compose passes TFACE_URL into the container):
  TFACE_URL=http://host.docker.internal:9000/verify
"""
import argparse
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

ARGS = None


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        self.rfile.read(length)
        print(f"{self.path}: {length} bytes, content-type={self.headers.get('Content-Type')}", flush=True)

        payload = {
            "liveness": ARGS.liveness,
            "livenessScore": ARGS.liveness_score,
            "deepfake": ARGS.deepfake,
            "deepfakeScore": ARGS.deepfake_score,
            "emotion": None,
            "age": None,
            "gender": "unknown",
            "ethnicity": None,
            "mask": None,
            "faceOcclusion": None,
            "faceQuality": {"blurriness": None, "illumination": None, "dark": None, "specularity": None, "light": None},
            "headPose": {"yaw": None, "pitch": None, "roll": None},
            "matchedPerson": ARGS.name,
            "inn": ARGS.pinfl,  # ключ сервиса называется inn, значение -- ПИНФЛ
            "similarity": ARGS.similarity,
        }
        response = json.dumps(payload).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(response)))
        self.end_headers()
        self.wfile.write(response)

    def log_message(self, *_):
        pass


def main():
    global ARGS
    parser = argparse.ArgumentParser()
    parser.add_argument("--pinfl", default="50905016450010", help="PINFL to return as the match")
    parser.add_argument("--name", default="Test Person", help="matchedPerson to return")
    parser.add_argument("--similarity", type=float, default=0.9)
    parser.add_argument("--liveness", default="real")
    parser.add_argument("--liveness-score", type=float, default=0.85)
    parser.add_argument("--deepfake", default="real")
    parser.add_argument("--deepfake-score", type=float, default=1.0)
    parser.add_argument("--port", type=int, default=9000)
    ARGS = parser.parse_args()

    print(f"tface mock on http://0.0.0.0:{ARGS.port}/verify -> pinfl={ARGS.pinfl} similarity={ARGS.similarity}")
    HTTPServer(("0.0.0.0", ARGS.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
