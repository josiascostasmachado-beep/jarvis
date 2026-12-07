```python
import os
from datetime import datetime

JARVIS_NAME = "JARVIS"

def iniciar():
    print("=" * 35)
    print("JARVIS CORE")
    print("Sistema inicializado.")
    print("Horário:", datetime.now().strftime("%H:%M:%S"))
    print("Status: ONLINE")
    print("=" * 35)

if __name__ == "__main__":
    iniciar()
```