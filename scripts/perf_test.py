#!/usr/bin/env python3
"""
SmartDesk AI HTTP 接口压测脚本（仅依赖 Python 3 标准库，无需 pip 安装）

用法：
  python3 scripts/perf_test.py --base-url http://localhost:8080
"""

import argparse
import concurrent.futures
import json
import statistics
import time
import urllib.error
import urllib.parse
import urllib.request


def percentile(sorted_vals, pct):
    if not sorted_vals:
        return 0.0
    idx = min(len(sorted_vals) - 1, max(0, int(len(sorted_vals) * pct) - 1))
    return sorted_vals[idx]


def http_get(url, timeout=10):
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(url, timeout=timeout) as resp:
            resp.read()
            return resp.status, (time.perf_counter() - t0) * 1000.0
    except urllib.error.HTTPError as e:
        return e.code, (time.perf_counter() - t0) * 1000.0
    except Exception:
        return 0, (time.perf_counter() - t0) * 1000.0


def run_benchmark(name, url, total_requests, concurrency):
    latencies = []
    ok_count = 0
    err_count = 0

    t_start = time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=concurrency) as pool:
        futures = [pool.submit(http_get, url) for _ in range(total_requests)]
        for f in concurrent.futures.as_completed(futures):
            status, latency_ms = f.result()
            latencies.append(latency_ms)
            if 200 <= status < 300:
                ok_count += 1
            else:
                err_count += 1

    elapsed = max(0.001, time.perf_counter() - t_start)
    latencies.sort()
    qps = total_requests / elapsed
    print(
        f"{name:<30} | req={total_requests:<4} | c={concurrency:<2} | "
        f"ok={ok_count:<4} err={err_count:<3} | QPS={qps:7.1f} | "
        f"avg={statistics.mean(latencies):6.1f}ms | "
        f"P50={percentile(latencies, 0.50):6.1f}ms | "
        f"P95={percentile(latencies, 0.95):6.1f}ms | "
        f"P99={percentile(latencies, 0.99):6.1f}ms"
    )


def test_rate_limit(base_url):
    """连续突发请求验证 Redis + Lua QPS 限流保护是否生效"""
    url = f"{base_url}/api/chat/stream"
    payload = json.dumps({
        "userId": "perf-ratelimit-user",
        "message": "ping",
        "mode": "DIRECT",
        "routePreference": "LOCAL"
    }).encode("utf-8")

    def fire(_):
        req = urllib.request.Request(url, data=payload, headers={"Content-Type": "application/json"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                body = resp.read(256).decode("utf-8", errors="ignore")
                return "QPS 限流" in body or resp.status == 429
        except urllib.error.HTTPError as e:
            return e.code == 429
        except Exception:
            return False

    with concurrent.futures.ThreadPoolExecutor(max_workers=12) as pool:
        results = list(pool.map(fire, range(12)))
    limited = sum(1 for r in results if r)
    print(f"RateLimit Burst (12 concurrent) | triggered={limited}/12 (expected > 0 when qps-per-user=5)")


def main():
    parser = argparse.ArgumentParser(description="SmartDesk AI HTTP Performance Test")
    parser.add_argument("--base-url", default="http://localhost:8080", help="Target service URL")
    parser.add_argument("--with-ratelimit", action="store_true", help="Also run chat QPS rate-limit burst test")
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    print(f"=== SmartDesk AI Performance Benchmark ({base}) ===")
    run_benchmark("GET /api/tickets", f"{base}/api/tickets?status=ALL", total_requests=200, concurrency=20)
    run_benchmark("GET /api/metrics/overview", f"{base}/api/metrics/overview", total_requests=100, concurrency=20)
    run_benchmark("GET /api/knowledge/documents", f"{base}/api/knowledge/documents", total_requests=100, concurrency=20)
    query = urllib.parse.quote("报销标准")
    run_benchmark("GET /api/knowledge/search", f"{base}/api/knowledge/search?query={query}&topK=4", total_requests=40, concurrency=8)

    if args.with_ratelimit:
        test_rate_limit(base)


if __name__ == "__main__":
    main()
