using System;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEngine;

public sealed class MinecraftAvatarWindow : EditorWindow
{
    private const string FolderKey = "MinecraftAvatar.ExportFolder";
    private const string Menu = "Tools/Minecraft Avatar/";
    [SerializeField] private GameObject avatar;
    [SerializeField] private Vector2 scroll;
    [SerializeField] private string exportedPath;
    private string error;

    [MenuItem(Menu + "アバターを変換", false, 1)]
    [MenuItem(Menu + "Export Selected Avatar")]
    public static void Open()
    {
        var window = GetWindow<MinecraftAvatarWindow>();
        window.titleContent = new GUIContent("Minecraft Avatar");
        window.minSize = new Vector2(490, 420);
        window.UseSelection();
        window.Show();
    }

    private void UseSelection()
    {
        var selection = Selection.activeGameObject;
        if (!selection) return;
        var animator = selection.GetComponentInParent<Animator>(true);
        SetAvatar(animator ? animator.gameObject : selection);
    }

    private void SetAvatar(GameObject selected)
    {
        if (avatar == selected) return;
        avatar = selected;
        error = null;
        exportedPath = null;
    }

    private void OnGUI()
    {
        scroll = EditorGUILayout.BeginScrollView(scroll);
        EditorGUILayout.Space(12);
        EditorGUILayout.LabelField("Minecraft 用にアバターを変換", EditorStyles.largeLabel);
        EditorGUILayout.LabelField("Unity のアバターを .mcavatar に変換して、マイクラへ持ち込みます。", EditorStyles.wordWrappedLabel);
        EditorGUILayout.Space(14);

        EditorGUILayout.LabelField("1  アバターを選ぶ", EditorStyles.boldLabel);
        EditorGUILayout.LabelField("Hierarchy のアバター本体か、Project のプレハブを下の欄にドラッグ。", EditorStyles.wordWrappedLabel);
        using (new EditorGUILayout.HorizontalScope())
        {
            SetAvatar((GameObject)EditorGUILayout.ObjectField(avatar, typeof(GameObject), true));
            using (new EditorGUI.DisabledScope(!Selection.activeGameObject))
                if (GUILayout.Button("現在の選択を使う", GUILayout.Width(135))) UseSelection();
        }
        bool hasMesh = avatar && HasMesh(avatar);
        string status = !avatar ? "アバターを選ぶと、ここに変換できる内容が出ます。"
            : !hasMesh ? "有効なメッシュが見つかりません。衣装や骨ではなく、アバター本体を選んでください。"
            : MinecraftAvatarExporter.HumanoidRoles(avatar) != null
                ? "Humanoid を検出しました。マイクラで移動モーションが使えます。"
                : "Humanoid の骨がそろっていません。現在のポーズを使った表示用モデルとして変換できます。";
        EditorGUILayout.HelpBox(status, !avatar || hasMesh ? MessageType.Info : MessageType.Warning);
        EditorGUILayout.Space(11);

        EditorGUILayout.LabelField("2  .mcavatar を保存する", EditorStyles.boldLabel);
        EditorGUILayout.LabelField("保存したファイルは F8 の画面へドラッグできます。最初は覚えやすい場所に保存してください。", EditorStyles.wordWrappedLabel);
        using (new EditorGUI.DisabledScope(!hasMesh))
            if (GUILayout.Button("変換して保存…", GUILayout.Height(34))) Save();
        if (!string.IsNullOrEmpty(error)) EditorGUILayout.HelpBox(error, MessageType.Error);

        EditorGUILayout.Space(11);
        EditorGUILayout.LabelField("3  マイクラで使う", EditorStyles.boldLabel);
        EditorGUILayout.LabelField("ワールドで F8 を押し、開いた一覧に .mcavatar をドラッグ。保存したファイルを選ぶと切り替わります。", EditorStyles.wordWrappedLabel);
        if (!string.IsNullOrEmpty(exportedPath))
        {
            EditorGUILayout.HelpBox("保存済み  " + Path.GetFileName(exportedPath), MessageType.Info);
            if (GUILayout.Button("保存したファイルを表示")) EditorUtility.RevealInFinder(exportedPath);
        }
        EditorGUILayout.Space(10);
        EditorGUILayout.EndScrollView();
    }

    private static bool HasMesh(GameObject root) =>
        root.GetComponentsInChildren<SkinnedMeshRenderer>().Any(renderer => renderer.enabled && renderer.sharedMesh)
        || root.GetComponentsInChildren<MeshFilter>().Any(filter =>
            filter.sharedMesh && filter.TryGetComponent<MeshRenderer>(out var renderer) && renderer.enabled);

    private void Save()
    {
        var folder = EditorPrefs.GetString(FolderKey, "");
        if (!Directory.Exists(folder))
            folder = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
        string name = string.Concat(avatar.name.Select(c => Path.GetInvalidFileNameChars().Contains(c) ? '-' : c)).Trim();
        var path = EditorUtility.SaveFilePanel("Minecraft 用アバターを保存", folder, name, "mcavatar");
        if (string.IsNullOrEmpty(path)) return;

        error = null;
        exportedPath = null;
        try
        {
            EditorUtility.DisplayProgressBar("Minecraft Avatar", "アバターを変換しています…", .5f);
            MinecraftAvatarExporter.Export(avatar, path);
            EditorPrefs.SetString(FolderKey, Path.GetDirectoryName(path));
            exportedPath = path;
        }
        catch (Exception exception)
        {
            Debug.LogException(exception);
            error = "変換できませんでした。 " + exception.Message;
        }
        finally { EditorUtility.ClearProgressBar(); }
    }
}
