"""Media skill — split into sub-skills (radarr / sonarr / prowlarr /
jellyseerr / system / trakt).

The parent ``media`` namespace owns no tools; it is a discovery index. Each
subpackage import runs its ``@tool_register`` side-effects so the registry is
populated when ``import_all()`` imports this package.
"""

from tools.media.jellyseerr import jellyseerr
from tools.media.prowlarr import prowlarr
from tools.media.radarr import radarr
from tools.media.sonarr import sonarr
from tools.media.system import system
from tools.media.trakt import trakt
