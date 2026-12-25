# Historical plugin-manager worker fixture

Test-only, never packaged into the application. Canonical source is the unmodified MIT-licensed `@deepseek-ai/dsh-plugin-manager` 0.2.1-rc.5 module; LICENSE is retained. Recipe sources and exact byte hashes are pinned in manifest.json. The historical recipe remains byte-identical.

The rc1 module changed its bundle listing and cannot reproduce a historical V1 worker by merely replacing expected hashes. Keep the historical canonical/recipes separate, exercise real Java reconstruction and V1 negative behavior, then require migration to the current full managed chain.
