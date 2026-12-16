# RulesLawyer Podman Quadlet Deployment (Linux VM)

These [Podman Quadlet](https://docs.podman.io/en/latest/markdown/podman-systemd.unit.5.html) units run `ruleslawyer-postgres` (`pgvector/pgvector:pg17`) and `ruleslawyer-app` as rootless systemd user services without requiring `podman-compose`.

## Setup Steps

1. **Build the container image** from the `RulesLawyer` project root:
   ```bash
   podman build -t localhost/ruleslawyer:latest .
   ```

2. **Create the environment file** from `deploy/quadlet/ruleslawyer.env.example`:
   ```bash
   mkdir -p ~/.config/ruleslawyer
   cp deploy/quadlet/ruleslawyer.env.example ~/.config/ruleslawyer/ruleslawyer.env
   chmod 600 ~/.config/ruleslawyer/ruleslawyer.env
   # Edit ~/.config/ruleslawyer/ruleslawyer.env: set POSTGRES_PASSWORD and your embedding profile
   ```
   > If you choose **Profile B (Local ONNX)** in `.env`, also update `Memory=3072M` in `ruleslawyer.container` before copying.

3. **Install the Quadlet files:**
   ```bash
   mkdir -p ~/.config/containers/systemd
   cp deploy/quadlet/*.network deploy/quadlet/*.volume deploy/quadlet/*.container ~/.config/containers/systemd/
   ```

4. **Enable lingering (so services stay up after SSH logout) and start:**
   ```bash
   loginctl enable-linger "$USER"
   systemctl --user daemon-reload
   systemctl --user enable --now ruleslawyer-postgres.service ruleslawyer.service
   ```

5. **Verify status and logs:**
   ```bash
   systemctl --user status ruleslawyer-postgres.service ruleslawyer.service
   journalctl --user -u ruleslawyer.service -f
   curl -sS http://127.0.0.1:8080/actuator/health
   ```
