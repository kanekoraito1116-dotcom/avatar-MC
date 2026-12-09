# ソースからビルドする

Java 21 を使用します。Windows のプロジェクト直下で実行します。

```powershell
.\gradlew.bat build
```

成果物は `build/libs/repiplayer-0.8.0.jar` です。Unity のツールソースは `unity/Assets/MinecraftAvatar/Editor` にあります。Unity プロジェクトの `Assets` に同じフォルダー構成で置くか、Releases の unitypackage をインポートできます。

配布版はアバターモデルを同梱せず、`.mcavatar` の持ち込みで使います。NeoForge MDK のライセンスは [TEMPLATE_LICENSE.txt](../TEMPLATE_LICENSE.txt) を参照してください。
