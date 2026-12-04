"""Tests avoid real platform downloads."""
import os
import secrets
import unittest
import tempfile
import types
import sys
from pathlib import Path
from unittest.mock import patch

os.environ.setdefault('ELLESON_API_KEY', secrets.token_urlsafe(32))
from fastapi.testclient import TestClient
import main


class ServerTests(unittest.TestCase):
    def setUp(self):
        self.client = TestClient(main.app)
        self.auth = {'X-API-Key': os.environ['ELLESON_API_KEY']}

    def test_auth_required(self):
        self.assertEqual(self.client.post('/api/jobs', json={'url': 'https://youtu.be/example'}).status_code, 401)

    def test_invalid_domains(self):
        for url in [
            'http://127.0.0.1/private', 'file:///etc/passwd',
            'https://youtube.com.evil.test/watch?v=123',
            'http://localhost:8000/', 'https://example.org/watch',
            'https://user:pass@youtube.com/watch?v=1',
        ]:
            with self.subTest(url=url):
                self.assertEqual(self.client.post('/api/jobs', json={'url': url}, headers=self.auth).status_code, 422)

    def test_accepted_queued_job(self):
        with patch.object(main.pool, 'submit') as mock_submit:
            response = self.client.post('/api/jobs', json={'url': 'https://www.instagram.com/reel/ABC/', 'quality': 720}, headers=self.auth)
            self.assertEqual(response.status_code, 202)
            data = response.json()
            self.assertEqual(data['status'], 'queued')
            self.assertEqual(self.client.get(f"/api/jobs/{data['id']}", headers=self.auth).status_code, 200)
            mock_submit.assert_called_once()
            with main.mutex:
                main.jobs.pop(data['id'], None)


    def test_worker_and_file_delivery_with_fake_downloader(self):
        class FakeYoutubeDL:
            def __init__(self, options):
                self.options = options
            def __enter__(self):
                return self
            def __exit__(self, *args):
                pass
            def extract_info(self, url, download):
                target = Path(self.options['outtmpl'].replace('%(ext)s', 'mp4'))
                target.write_bytes(b'fake-mp4-test-data')
                return {'title': 'Example video'}

        with tempfile.TemporaryDirectory() as directory:
            item = main.Job(id='fake-job-id', source_url='https://youtu.be/ABCDEF', quality=720)
            with patch.object(main, 'DATA_DIR', Path(directory)), patch.dict(sys.modules, {
                'yt_dlp': types.SimpleNamespace(YoutubeDL=FakeYoutubeDL),
                'yt_dlp.utils': types.SimpleNamespace(DownloadError=Exception),
            }):
                main.download_worker(item)
                self.assertEqual(item.status, 'ready')
                self.assertEqual(item.progress, 100)
                with main.mutex:
                    main.jobs[item.id] = item
                response = self.client.get('/api/jobs/fake-job-id/download', headers=self.auth)
                self.assertEqual(response.status_code, 200)
                self.assertEqual(response.content, b'fake-mp4-test-data')
                with main.mutex:
                    main.jobs.pop(item.id, None)

    def test_safe_filename(self):
        self.assertEqual(main.safe_filename('../video: example', 'mp4'), 'video_ example.mp4')


if __name__ == '__main__':
    unittest.main()
