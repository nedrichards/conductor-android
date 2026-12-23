# SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
# See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
#
# Libraries (Media3, Play Services Cast, OkHttp, Coil, kotlinx.serialization) ship
# their own consumer keep rules. Add only app-specific or missing rules here.

# Conductor gates debug logs behind BuildConfig.DEBUG and disables Media3 logging.
