# Speech

VoiceInput wraps push-to-talk Android SpeechRecognizer. The Activity handles RECORD_AUDIO
permission, prefers the on-device recognizer when available, shows a transcript before
Run/Teach, and destroys/cancels recognition on pause. Text entry remains available.
Voice errors and stale callbacks never start automation.
