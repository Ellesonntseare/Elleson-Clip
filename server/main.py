"""Elleson Clip: self-hosted, authenticated video download service.

Use only for media you have permission to save. No DRM, login, or access-control bypass.
"""
from __future__ import annotations

import hmac
import mimetypes
import os
import re
import shutil
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path
from urllib.parse import urlparse

from dotenv import load_dotenv
from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

load_dotenv(Path(__file__).with_name('.env'))
API_KEY = os.getenv('ELLESON_API_KEY', '')
if len(API_KEY) < 24 or API_KEY.startswith('REPLACE_'):
    raise RuntimeError('ELLESON_API_KEY must be at least 24 characters. See README.md.')

DATA_DIR = Path(os.getenv('ELLESON_DOWNLOADS_DIR', str(Path(__file__).with_name('downloads')))).resolve()
DATA_DIR.mkdir(parents=True, exist_ok=True)
MAX_BYTES = 500 * 1024 * 1024
MAX_ACTIVE = 4
TTL_SECONDS = 3600
ALLOWED_HOSTS = {
    'youtube.com', 'www.youtube.com', 'm.youtube.com', 'music.youtube.com', 'youtu.be',
    'facebook.com', 'www.facebook.com', 'm.facebook.com', 'web.facebook.com', 'fb.watch',
    'instagram.com', 'www.instagram.com', 'instagr.am', 'www.instagr.am',
}

app = FastAPI(title='Elleson Clip Server', docs_url=None, redoc_url=None, openapi_url=None)
pool = ThreadPoolExecutor(max_workers=2, thread_name_prefix='elleson-download')
mutex = threading.RLock()


@dataclass
class Job:
    id: str
    source_url: str
    quality: int
    status: str = 'queued'
    progress: int = 0
    title: str = ''
    error: str = ''
    file_path: Path | None = None
    file_name: str = ''
    created_at: float = field(default_factory=time.time)
    finished_at: float | None = None


jobs: dict[str, Job] = {}


class CreateJob(BaseModel):
    url: str = Field(min_length=8, max_length=4096)
    quality: int = Field(default=720)


def require_key(x_api_key: str | None = Header(default=None)) -> None:
    if not x_api_key or not hmac.compare_digest(x_api_key, API_KEY):
        raise HTTPException(status_code=401, detail='Incorrect server API key')


def validate_url(value: str) -> str:
    """Reject arbitrary hosts, credentials, non-http schemes and playlist-only links."""
    value = value.strip()
    try:
        parsed = urlparse(value)
        host = parsed.hostname
        port = parsed.port  # Raises for invalid ports.
    except ValueError as exc:
        raise ValueError('Invalid URL') from exc
    if parsed.scheme not in {'http', 'https'} or not host or host.lower() not in ALLOWED_HOSTS:
        raise ValueError('Only YouTube, Facebook and Instagram video links are allowed')
    if parsed.username or parsed.password or port not in {None, 80, 443}:
        raise ValueError('Credentials and custom ports are not supported')
    if not parsed.path or parsed.path == '/':
        raise ValueError('Share a video or reel URL, not just the site homepage')
    return value


def safe_filename(title: str, extension: str) -> str:
    cleaned = re.sub(r'[^\w \-().]', '_', title, flags=re.UNICODE).strip(' ._-')[:80]
    return (cleaned or 'video') + '.' + (extension if extension in {'mp4', 'webm', 'mkv', 'mov'} else 'mp4')


def as_public(job: Job) -> dict:
    return {
        'id': job.id, 'status': job.status, 'progress': job.progress,
        'title': job.title, 'error': job.error, 'filename': job.file_name,
    }


def clean_expired() -> None:
    now = time.time()
    with mutex:
        for identifier, item in list(jobs.items()):
            if item.finished_at and now - item.finished_at > TTL_SECONDS:
                del jobs[identifier]
                shutil.rmtree(DATA_DIR / identifier, ignore_errors=True)


def download_worker(job: Job) -> None:
    directory = DATA_DIR / job.id
    try:
        from yt_dlp import YoutubeDL
        from yt_dlp.utils import DownloadError
        directory.mkdir(parents=True, exist_ok=False)
        with mutex:
            job.status = 'downloading'

        def progress_hook(update: dict) -> None:
            status = update.get('status')
            if status == 'downloading':
                total = update.get('total_bytes') or update.get('total_bytes_estimate')
                downloaded = update.get('downloaded_bytes', 0)
                if downloaded > MAX_BYTES:
                    raise DownloadError('File exceeds server 500 MB limit')
                if total:
                    with mutex:
                        job.progress = min(98, int(100 * downloaded / total))

        limit = job.quality
        video_format = (
            f'bestvideo[ext=mp4][height<={limit}]+bestaudio[ext=m4a]/'
            f'best[ext=mp4][height<={limit}]/best[height<={limit}]'
        )
        opts = {
            'format': video_format,
            'outtmpl': str(directory / 'clip.%(ext)s'),
            'merge_output_format': 'mp4',
            'noplaylist': True,
            'playlist_items': '1',
            'max_filesize': MAX_BYTES,
            'socket_timeout': 25,
            'retries': 2,
            'fragment_retries': 2,
            'concurrent_fragment_downloads': 2,
            'progress_hooks': [progress_hook],
            'quiet': True,
            'no_warnings': True,
            'overwrites': False,
        }
        with YoutubeDL(opts) as ydl:
            info = ydl.extract_info(job.source_url, download=True)
        if not info:
            raise RuntimeError('No accessible video found at this link')

        candidates = [p for p in directory.iterdir() if p.is_file() and p.suffix.lower() in {'.mp4', '.webm', '.mkv', '.mov'}]
        if not candidates:
            raise RuntimeError('The server did not produce a playable video file')
        video_file = max(candidates, key=lambda p: p.stat().st_size)
        if video_file.stat().st_size > MAX_BYTES:
            raise RuntimeError('Downloaded video exceeds 500 MB limit')
        title = str(info.get('title') or 'video')
        with mutex:
            job.title = title
            job.file_name = safe_filename(title, video_file.suffix.lower().lstrip('.'))
            job.file_path = video_file
            job.status = 'ready'
            job.progress = 100
            job.finished_at = time.time()
    except Exception as exc:
        with mutex:
            job.status = 'failed'
            job.error = str(exc)[:300] or type(exc).__name__
            job.finished_at = time.time()
        shutil.rmtree(directory, ignore_errors=True)


@app.get('/health')
def health() -> dict:
    return {'ok': True, 'service': 'elleson-clip'}


@app.post('/api/jobs', status_code=202, dependencies=[Depends(require_key)])
def create_job(request: CreateJob) -> dict:
    clean_expired()
    try:
        url = validate_url(request.url)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    if request.quality not in {360, 720, 1080}:
        raise HTTPException(status_code=422, detail='Quality must be 360, 720 or 1080')
    with mutex:
        active = sum(item.status in {'queued', 'downloading'} for item in jobs.values())
        if active >= MAX_ACTIVE:
            raise HTTPException(status_code=429, detail='Download queue full, try again later')
        item = Job(id=uuid.uuid4().hex, source_url=url, quality=request.quality)
        jobs[item.id] = item
    pool.submit(download_worker, item)
    return as_public(item)


@app.get('/api/jobs/{job_id}', dependencies=[Depends(require_key)])
def job_status(job_id: str) -> dict:
    clean_expired()
    with mutex:
        item = jobs.get(job_id)
        if not item:
            raise HTTPException(status_code=404, detail='Job not found or expired')
        return as_public(item)


@app.get('/api/jobs/{job_id}/download', dependencies=[Depends(require_key)])
def job_download(job_id: str):
    clean_expired()
    with mutex:
        item = jobs.get(job_id)
        if not item:
            raise HTTPException(status_code=404, detail='Job not found or expired')
        if item.status != 'ready' or not item.file_path or not item.file_path.is_file():
            raise HTTPException(status_code=409, detail='File not ready')
        filename = item.file_name
        path = item.file_path
    return FileResponse(path, filename=filename, media_type=mimetypes.guess_type(filename)[0] or 'application/octet-stream')
