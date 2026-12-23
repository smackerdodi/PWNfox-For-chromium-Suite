# Third-party notices

This extension is a similar of the Burp Suite extension PwnFox For Chromium
(which is itself a port of yeswehack's PwnFox): same profiles, same header,
same colours, rewritten against Open Suite's extension API. The browser
extensions it writes (header, proxy settings editor, theme) are its own, but
the behaviour and interface come from that work, and its licence is reproduced
here as the MIT licence requires.

## PwnFox For Chromium

- Upstream: https://github.com/PortSwigger/pwnfox-for-chromium
- Licence: MIT
- Copyright (c) 2024 Maksym Vatsyk

The original licence text, verbatim:

```
MIT License

Copyright (c) 2024 Maksym Vatsyk

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## PwnFox

The Burp Suite extension this family descends from:
https://github.com/yeswehack/PwnFox (no licence file published upstream).

## Open Suite

Open Suite itself is AGPL-3.0. This extension is loaded into it at run time and
is not a derived work of it; no Open Suite source is copied here, and the
extension is compiled against its published extension API
(`opensuite.core.ToolModule`, `opensuite.core.ExtensionHooks`).
