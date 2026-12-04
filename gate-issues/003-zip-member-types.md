# 003: which member types a plain zip may contain

**Fixture and check:** K-05 on `zip/Z11-web-page-export.zip` (expects 0) and `t3/zip-unknown-member.zip` (expects 6).

**Observed.** The contract supports six formats (docx, xlsx, pptx, HTML, txt, zip; CONTRACT 1.2 and 1.6) and says unknown members are never copied (1.3). `zip/Z11` contains, besides the page:

- `<name>_files/image001.png`, a PNG with a canary in a text chunk;
- `<name>_files/filelist.xml`, an XML file with the page name in `HRef`.

Neither is one of the six formats, yet the fixture expects exit 0, the PNG is checked by S-08, and the canaries in both must be gone. `t3/zip-unknown-member` expects a `.bin` member to be refused.

**Why it matters.** The sanitizer needs a rule for what it may claim inside an archive. "Whatever makes Z11 pass" is fitting the fixture.

**Proposed change.** Add to CONTRACT 1.3: "Inside an archive, a member may also be an image (replaced by a placeholder, C6) or well-formed XML (every text node and attribute value scrambled; references to sibling members follow their new names). Such files are not supported as top-level inputs." The plan assumes this.

**For information.** Real Word "Web Page" exports also contain `themedata.thmx` (an Office theme package, not one of the supported types) and `editdata.mso` (binary). Under this proposal both are unknown members, so those exports are refused with exit 6 unless `--unknown-members omit` is given. See 012 for the owner's decision to make `omit` the default.
