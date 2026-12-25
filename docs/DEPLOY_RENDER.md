# Deploy Backend QuantPulse ke Render.com (Free Tier)

Panduan ringkas klik-dan-deploy backend FastAPI (`backend/quantum_quant_api.py`) dari repositori `widaditulus/AISTUDIO-BOT` ke **Render.com Free Web Service** (512 MB RAM, 0.1 vCPU, tanpa kartu kredit).

> **Penting (K3 & K4):** Server Render ini hanya untuk **Pemantauan Saja / Simulasi Paper**. Backend menolak penutupan posisi `live_spot` (`HTTP 409`). Eksekusi order Spot live tetap hanya berjalan lokal di perangkat Android (`Mode Lokal HP`).

---

## 1. Langkah Klik-dan-Deploy (Blueprint `render.yaml`)

1. Pastikan branch aktif yang memuat `render.yaml` sudah ter-push ke GitHub `https://github.com/widaditulus/AISTUDIO-BOT`.
2. Login ke [dashboard.render.com](https://dashboard.render.com) menggunakan akun GitHub.
3. Klik **New +** → **Blueprint**.
4. Pilih repositori **`widaditulus/AISTUDIO-BOT`** dan pilih branch target.
5. Render akan membaca `render.yaml` di root repo (`plan: free`, region `singapore`, health check `/health`).
6. Saat diminta mengisi Environment Variable **`QUANTUM_API_TOKEN`**, masukkan token acak kuat (minimal 32 karakter). Jangan simpan token di repositori.
   - Contoh buat token di PowerShell lokal:
     ```powershell
     [Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
     ```
7. Klik **Apply** / **Deploy** dan tunggu hingga status menjadi **Live**.
8. Salin URL HTTPS layanan (contoh: `https://quantpulse-backend.onrender.com`).

---

## 2. Environment Variables di Render

| Key | Wajib | Nilai / Catatan |
|---|---|---|
| `QUANTUM_API_TOKEN` | **Ya** | Isi manual di dashboard Render (`sync: false`). Jika kosong, endpoint privat fail-closed **HTTP 503**. |
| `QUANTUM_SIGNALS_DB_PATH` | Opsional | Default di `render.yaml`: `/tmp/quantum_signals.db` (tidak menyentuh DB produksi). |
| `QUANTUM_RUNTIME_DB_PATH` | Opsional | Default di `render.yaml`: `/tmp/quantum_runtime_state.db` (tidak menyentuh DB produksi). |
| `PYTHON_VERSION` | Opsional | `3.11.9` (selaras lingkungan uji). |

---

## 3. Verifikasi & Koneksi dari Aplikasi Android

1. Uji health check publik (tanpa token, tidak membocorkan status bot/bursa):
   ```text
   GET https://<nama-service>.onrender.com/health
   → {"status":"ok","service":"quantpulse-backend"}
   ```
2. Di aplikasi QuantPulse Android → **Pengaturan** → tab **VPS / API**:
   - **URL VPS:** `https://<nama-service>.onrender.com` (wajib HTTPS)
   - **API Token:** nilai `QUANTUM_API_TOKEN` yang sama persis
   - Mode VPS hanya boleh dipilih bila **tidak ada posisi `live_spot` aktif** (guard K3).

---

## 4. Batasan Render Free Tier (Wajib Diketahui)

- **Auto-sleep setelah 15 menit idle:** Layanan akan tertidur bila tidak ada request masuk selama 15 menit. Request pertama setelah sleep membutuhkan cold start (~30–60 detik).
- **SQLite ephemeral:** Filesystem lokal Render Free Tier (`/tmp/*.db`) **tidak persisten** — data runtime dan riwayat sinyal di server akan reset setiap kali container redeploy, restart, atau spin-down/bangun ulang.
- **Jangan gunakan untuk eksekusi uang riil:** Karena cold start, ephemeral storage, dan ketiadaan adaptor bursa di backend (K4), gunakan layanan ini hanya untuk pemantauan & simulasi.
