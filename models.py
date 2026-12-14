# The dev session queue's model registry, vendored for the e2e API
# doubles (scripts/android-e2e/dev_queue_manager/backend.py imports it
# by path). The server owns the real one; this copy exists so the
# doubles and the app's model-dropdown paths exercise the same shape.
MODEL_OPTIONS = [
    ("muse/muse-coding", "Muse", None),
    ("zai/glm-5.3-flash", "GLM-5.3-Flash", "pi"),
    ("zai/glm-5.3", "GLM-5.3", "pi"),
    ("zai/glm-5.4", "GLM-5.4", "pi"),
    ("claude-opus-5-5", "Claude Opus 5.5", "claudeAgent"),
    ("claude-sonnet-5-5", "Claude Sonnet 5.5", "claudeAgent"),
    ("claude-fable-5-2", "Claude Fable 5.2", "claudeAgent"),
    ("claude-haiku-5-5", "Claude Haiku 5.5", "claudeAgent"),
]
