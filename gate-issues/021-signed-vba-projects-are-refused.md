# 021: signed macro projects are refused because their signature parts are not removable

**Fixture and check:** none committed. K-05 would apply to any `.docm`, `.xlsm` or `.pptm` whose VBA project is digitally signed.

**Observed.** CONTRACT 1.8 lists the parts the tool may remove. The VBA project (`vbaProject.bin`) and `vbaData.xml` are on that list, so an unsigned macro-enabled document is sanitized with the project removed. A signed project also carries one or more signature parts, with relationships from `vbaProject.bin`:

| Part | Relationship type (MS-OFFMACRO2) |
|---|---|
| `vbaProjectSignature.bin` | `http://schemas.microsoft.com/office/2006/relationships/vbaProjectSignature` |
| `vbaProjectSignatureAgile.bin` | `http://schemas.microsoft.com/office/2014/relationships/vbaProjectSignatureAgile` |
| `vbaProjectSignatureV3.bin` | `http://schemas.microsoft.com/office/2020/07/relationships/vbaProjectSignatureV3` |

These parts are not on the removable list, so under default-deny the tool refuses the whole document with exit 6. That is correct under the current contract. Nothing leaks.

**Why it should change.** A signature part signs only the VBA project, and the project is removed anyway. Once the project is gone, the signature has nothing to sign, and it holds certificate data (signer name, organisation) that is content. Refusing the document helps nobody: the caller cannot get a sanitized copy of any signed macro document.

**Proposed change** (a `pipeline-change` pull request):

1. CONTRACT 1.8: add the three signature parts above to the removable list, removed together with the VBA project they belong to.
2. `gate/policy.py`: the same parts on the removable list.
3. A fixture: a `.docm` with a signed VBA project, expecting exit 0, with the project and every signature part gone and no dangling relationship or content-type entry.

The keyboard-customization and toolbar parts of `.docm` files (`customizations.xml`, `attachedToolbars.bin`) raise the same question. They hold macro bindings and toolbar labels, which are content. Today they are exit 6.
