using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using CompressionLevel = System.IO.Compression.CompressionLevel;
using System.Linq;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;
using UnityEngine.Rendering;
using Object = UnityEngine.Object;

public static class MinecraftAvatarExporter
{
    private const float PlayerScale = .9375f;
    private const int MaxTriangles = 250000;
    private const int MaxBones = 4096;
    private const long MaxArchive = 144L * 1024 * 1024;
    private static readonly HumanBodyBones[] HumanRoles = {
        HumanBodyBones.Hips, HumanBodyBones.Chest, HumanBodyBones.Head,
        HumanBodyBones.LeftUpperArm, HumanBodyBones.LeftLowerArm, HumanBodyBones.LeftHand,
        HumanBodyBones.RightUpperArm, HumanBodyBones.RightLowerArm, HumanBodyBones.RightHand,
        HumanBodyBones.LeftUpperLeg, HumanBodyBones.LeftLowerLeg, HumanBodyBones.LeftFoot,
        HumanBodyBones.RightUpperLeg, HumanBodyBones.RightLowerLeg, HumanBodyBones.RightFoot
    };

    private sealed class Part
    {
        public Vector3[] Positions;
        public Vector3[] Normals;
        public Vector2[] UV;
        public BoneWeight[] Weights;
        public int[] Bones;
        public int FallbackBone;
    }

    private sealed class Section
    {
        public Part Part;
        public int Index;
        public int[] Triangles;
        public Vector2 Scale = Vector2.one;
        public Vector2 Offset;
    }

    private sealed class Pixels
    {
        public Texture Source;
        public Color Tint;
    }

    public static void Export(GameObject source, string path)
    {
        if (!source) throw new ArgumentNullException(nameof(source));
        path = Path.GetFullPath(path);
        Directory.CreateDirectory(Path.GetDirectoryName(path));
        if (!path.EndsWith(".mcavatar", StringComparison.OrdinalIgnoreCase))
            throw new ArgumentException("Avatar filenames must end in .mcavatar");
        if (!EditorUtility.IsPersistent(source))
        {
            Write(source, source.name, path);
            return;
        }

        var preview = EditorSceneManager.NewPreviewScene();
        try
        {
            var instance = (GameObject)PrefabUtility.InstantiatePrefab(source, preview);
            if (!instance) throw new InvalidOperationException("Could not instantiate the avatar prefab");
            Write(instance, source.name, path);
        }
        finally { EditorSceneManager.ClosePreviewScene(preview); }
    }

    internal static Transform[] HumanoidRoles(GameObject root)
    {
        var animator = root.GetComponentsInChildren<Animator>(true)
            .FirstOrDefault(candidate => candidate.avatar && candidate.avatar.isValid && candidate.avatar.isHuman);
        var roles = animator ? HumanRoles.Select(animator.GetBoneTransform).ToArray() : null;
        if (roles != null && !roles[1])
            roles[1] = animator.GetBoneTransform(HumanBodyBones.UpperChest) ?? animator.GetBoneTransform(HumanBodyBones.Spine);
        if (roles != null && (roles.Any(role => !role) || roles.Distinct().Count() != roles.Length)) roles = null;
        return roles;
    }

    private static void Write(GameObject root, string name, string path)
    {
        var roles = HumanoidRoles(root);

        var basis = Matrix4x4.TRS(root.transform.position, root.transform.rotation, Vector3.one).inverse;
        Vector3 Point(Transform bone) => basis.MultiplyPoint3x4(bone.position);
        float sign = roles == null || Point(roles[3]).x >= Point(roles[6]).x ? 1 : -1;
        var roleIndex = new Dictionary<Transform, int>();
        if (roles != null)
            for (int i = 0; i < roles.Length; i++) roleIndex.Add(roles[i], i);
        var joints = new List<byte>();
        var jointIndices = new Dictionary<Transform, int>();
        int Joint(Transform bone)
        {
            if (roles == null) return 0;
            if (!bone) bone = roles[0];
            if (jointIndices.TryGetValue(bone, out int existing)) return existing;
            if (joints.Count >= MaxBones) throw new InvalidOperationException("Avatar has more than 4096 weighted joints.");
            int role = 0;
            for (var ancestor = bone; ancestor; ancestor = ancestor.parent)
                if (roleIndex.TryGetValue(ancestor, out role)) break;
            int next = joints.Count;
            joints.Add((byte)role);
            jointIndices.Add(bone, next);
            return next;
        }

        var pixels = new List<Pixels>();
        var materials = new Dictionary<Material, int>();
        int blank = -1;
        int TextureIndex(Material material, out Vector2 scale, out Vector2 offset)
        {
            scale = Vector2.one;
            offset = Vector2.zero;
            if (!material)
            {
                if (blank >= 0) return blank;
                blank = pixels.Count;
                pixels.Add(new Pixels { Tint = Color.white });
                return blank;
            }
            string slot = new[] { "_BaseMap", "_MainTex", "_BaseColorMap" }
                .FirstOrDefault(property => material.HasProperty(property) && material.GetTexture(property));
            Texture texture = slot == null ? material.mainTexture : material.GetTexture(slot);
            if (slot != null) { scale = material.GetTextureScale(slot); offset = material.GetTextureOffset(slot); }
            Color tint = material.HasProperty("_BaseColor") ? material.GetColor("_BaseColor")
                : material.HasProperty("_Color") ? material.GetColor("_Color") : Color.white;
            if (materials.TryGetValue(material, out int existing)) return existing;
            int index = pixels.FindIndex(entry => entry.Source == texture && entry.Tint == tint);
            if (index < 0)
            {
                index = pixels.Count;
                pixels.Add(new Pixels { Source = texture, Tint = tint });
            }
            materials.Add(material, index);
            return index;
        }

        var sections = new List<Section>();
        float floor = float.PositiveInfinity, ceiling = float.NegativeInfinity;
        int triangleCount = 0;
        foreach (var renderer in root.GetComponentsInChildren<Renderer>(true))
        {
            if (!renderer.enabled || !Visible(renderer.transform, root.transform)) continue;
            Mesh original;
            Mesh current;
            var skinned = renderer as SkinnedMeshRenderer;
            if (skinned)
            {
                original = skinned.sharedMesh;
                if (!original) continue;
                current = new Mesh();
            }
            else if (renderer is MeshRenderer && renderer.TryGetComponent(out MeshFilter filter) && filter.sharedMesh)
                original = current = filter.sharedMesh;
            else continue;
            try
            {
                if (skinned) skinned.BakeMesh(current);
                if (current.vertexCount == 0) continue;
                var local = basis * renderer.localToWorldMatrix;
                var normal = local.inverse.transpose;
                var part = new Part {
                    Positions = current.vertices.Select(local.MultiplyPoint3x4).ToArray(),
                    Normals = current.normals.Select(normal.MultiplyVector).ToArray(),
                    UV = current.uv,
                    Weights = roles != null && skinned ? original.boneWeights : Array.Empty<BoneWeight>(),
                    Bones = roles != null && skinned ? skinned.bones.Select(Joint).ToArray() : Array.Empty<int>(),
                    FallbackBone = Joint(renderer.transform)
                };
                foreach (var point in part.Positions)
                {
                    floor = Mathf.Min(floor, point.y);
                    ceiling = Mathf.Max(ceiling, point.y);
                }
                var slots = renderer.sharedMaterials;
                for (int sub = 0; sub < current.subMeshCount; sub++)
                {
                    if (current.GetTopology(sub) != MeshTopology.Triangles) continue;
                    var triangles = current.GetTriangles(sub);
                    if (triangles.Length == 0) continue;
                    triangleCount += triangles.Length / 3;
                    if (triangleCount > MaxTriangles || sections.Count >= 256)
                        throw new InvalidOperationException("Avatar exceeds 250,000 triangles or 256 mesh sections.");
                    Material material = slots.Length == 0 ? null : slots[Math.Min(sub, slots.Length - 1)];
                    int index = TextureIndex(material, out Vector2 scale, out Vector2 offset);
                    sections.Add(new Section { Part = part, Index = index, Triangles = triangles, Scale = scale, Offset = offset });
                }
            }
            finally { if (skinned) Object.DestroyImmediate(current); }
        }
        float height = ceiling - floor;
        if (triangleCount == 0 || height < .025f || height > 16 || float.IsNaN(height))
            throw new InvalidOperationException("Add a visible triangle mesh with a height between 0.025 m and 16 m.");
        if (pixels.Count > 64) throw new InvalidOperationException("Avatar exceeds 64 base textures.");

        Vector3 Pack(Vector3 p) => new Vector3(sign * p.x / PlayerScale, 1.501f - (p.y - floor) / PlayerScale, -p.z / PlayerScale);
        Vector3[] points = roles?.Select(bone => Pack(Point(bone))).ToArray();
        Vector3? viewPoint = DescriptorView(root, basis);
        var view = viewPoint ?? new Vector3(0, floor + height * .88f, Mathf.Min(.07f, height * .05f));
        float eyeHeight = Mathf.Clamp(view.y - floor, .1f, 16);
        float forward = Mathf.Clamp(view.z, -4, 4);
        if (name.Length > 100) name = name.Substring(0, 100);
        name = string.Concat(name.Where(character => !char.IsControl(character))).Trim();
        if (name.Length == 0) name = "Avatar";

        string staged = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            using (var output = File.Create(staged))
            using (var zip = new ZipArchive(output, ZipArchiveMode.Create))
            {
                using (var meta = Writer(zip, "avatar.bin"))
                {
                    Int(meta, 0x4D434131);
                    Int(meta, pixels.Count);
                    Float(meta, eyeHeight);
                    Float(meta, forward);
                }
                using (var text = new StreamWriter(zip.CreateEntry("name.txt").Open(), new UTF8Encoding(false)))
                    text.Write(name);
                if (points != null)
                    using (var rig = Writer(zip, "gait-rig.bin"))
                    {
                        Int(rig, 0x47415431);
                        Int(rig, joints.Count);
                        foreach (var point in points) PointData(rig, point);
                        rig.Write(joints.ToArray());
                    }

                // ZipArchive opens one entry for writing at a time; the mesh and
                // skin streams have the same section and triangle order.
                using (var writer = Writer(zip, "mesh.bin"))
                {
                    Int(writer, 0x52504933);
                    foreach (int role in new[] { 0, 2, 3, 6, 9, 12, 5, 8 })
                        PointData(writer, points == null ? Vector3.zero : points[role]);
                    Float(writer, height);
                    Int(writer, sections.Count);
                    foreach (var section in sections) WriteSection(writer, section, Pack, joints, points != null);
                }
                if (points != null)
                    using (var skin = Writer(zip, "weights.bin"))
                        foreach (var section in sections) WriteWeights(skin, section);
                long texels = 0;
                for (int i = 0; i < pixels.Count; i++)
                {
                    var item = pixels[i];
                    texels += TextureSize(item.Source, out int w, out int h);
                    if (texels > 32L * 1024 * 1024) throw new InvalidOperationException("Total texture size exceeds 32 megapixels.");
                    using (var texture = zip.CreateEntry("textures/" + i + ".png", CompressionLevel.NoCompression).Open())
                    {
                        var png = Encode(item, w, h);
                        texture.Write(png, 0, png.Length);
                    }
                }
            }
            using (var archive = ZipFile.OpenRead(staged))
                if (archive.Entries.Sum(entry => entry.Length) > MaxArchive || new FileInfo(staged).Length > MaxArchive)
                    throw new InvalidOperationException("Avatar file exceeds 144 MiB.");
            if (File.Exists(path)) File.Replace(staged, path, null);
            else File.Move(staged, path);
            Debug.Log($"Minecraft avatar export: {name}, {(points == null ? "Generic" : "Humanoid")}, {triangleCount} triangles → {path}");
        }
        finally { if (File.Exists(staged)) File.Delete(staged); }
    }

    private static void WriteSection(BinaryWriter output, Section section, Func<Vector3, Vector3> pack,
                                     List<byte> joints, bool human)
    {
        Int(output, section.Index);
        Int(output, -1);
        Int(output, section.Triangles.Length / 3);
        Int(output, 0);
        var part = section.Part;
        var weights = new float[6];
        for (int i = 0; i < section.Triangles.Length; i += 3)
        {
            int arm = -1;
            if (human)
            {
                int first = Dominant(part, section.Triangles[i], joints);
                if ((first == 2 || first == 3) && Dominant(part, section.Triangles[i + 1], joints) == first
                    && Dominant(part, section.Triangles[i + 2], joints) == first) arm = first;
            }
            output.Write(unchecked((byte)arm));
            for (int j = 0; j < 3; j++)
            {
                int v = section.Triangles[i + j];
                var uv = v < part.UV.Length ? part.UV[v] : Vector2.zero;
                uv = Vector2.Scale(uv, section.Scale) + section.Offset;
                PointData(output, pack(part.Positions[v]));
                Float(output, uv.x);
                Float(output, 1 - uv.y);
                var n = v < part.Normals.Length ? part.Normals[v].normalized : Vector3.up;
                Float(output, .92f + .08f * Mathf.Max(0, n.y * .6f + n.z * .8f));
                FillWeights(part, v, joints, human, weights);
                foreach (float weight in weights) Float(output, weight);
            }
        }
    }

    private static int Dominant(Part part, int vertex, List<byte> joints)
    {
        if (vertex >= part.Weights.Length) return JointGroup(joints[part.FallbackBone]);
        var weight = part.Weights[vertex];
        return JointGroup(joints[MapBone(part, weight.boneIndex0)]);
    }

    private static int JointGroup(int role)
    {
        if (role <= 2) return role == 2 ? 1 : 0;
        if (role <= 8) return role <= 5 ? 2 : 3;
        return role <= 11 ? 4 : 5;
    }

    private static void FillWeights(Part part, int vertex, List<byte> joints, bool human, float[] values)
    {
        Array.Clear(values, 0, values.Length);
        if (!human) { values[0] = 1; return; }
        if (vertex >= part.Weights.Length)
        {
            values[JointGroup(joints[part.FallbackBone])] = 1;
            return;
        }
        var w = part.Weights[vertex];
        float total = w.weight0 + w.weight1 + w.weight2 + w.weight3;
        if (total <= 0) { values[JointGroup(joints[part.FallbackBone])] = 1; return; }
        values[JointGroup(joints[MapBone(part, w.boneIndex0)])] += w.weight0 / total;
        values[JointGroup(joints[MapBone(part, w.boneIndex1)])] += w.weight1 / total;
        values[JointGroup(joints[MapBone(part, w.boneIndex2)])] += w.weight2 / total;
        values[JointGroup(joints[MapBone(part, w.boneIndex3)])] += w.weight3 / total;
    }

    private static int MapBone(Part part, int index) =>
        index >= 0 && index < part.Bones.Length ? part.Bones[index] : part.FallbackBone;

    private static void WriteWeights(BinaryWriter output, Section section)
    {
        var part = section.Part;
        foreach (int vertex in section.Triangles)
        {
            var w = vertex < part.Weights.Length ? part.Weights[vertex] : default;
            float total = w.weight0 + w.weight1 + w.weight2 + w.weight3;
            if (total <= 0)
            {
                output.Write((byte)1);
                Weight(output, part.FallbackBone, 1);
                continue;
            }
            output.Write((byte)((w.weight0 > 0 ? 1 : 0) + (w.weight1 > 0 ? 1 : 0)
                + (w.weight2 > 0 ? 1 : 0) + (w.weight3 > 0 ? 1 : 0)));
            if (w.weight0 > 0) Weight(output, MapBone(part, w.boneIndex0), w.weight0 / total);
            if (w.weight1 > 0) Weight(output, MapBone(part, w.boneIndex1), w.weight1 / total);
            if (w.weight2 > 0) Weight(output, MapBone(part, w.boneIndex2), w.weight2 / total);
            if (w.weight3 > 0) Weight(output, MapBone(part, w.boneIndex3), w.weight3 / total);
        }
    }

    private static bool Visible(Transform node, Transform root)
    {
        for (; node != root; node = node.parent) if (!node.gameObject.activeSelf) return false;
        return true;
    }

    private static Vector3? DescriptorView(GameObject root, Matrix4x4 basis)
    {
        var descriptor = root.GetComponents<Component>().FirstOrDefault(component =>
            component && (component.GetType().Name == "VRCAvatarDescriptor" || component.GetType().Name == "VRC_AvatarDescriptor"));
        if (!descriptor) return null;
        using (var serialized = new SerializedObject(descriptor))
        {
            var view = serialized.FindProperty("ViewPosition");
            return view == null ? null : (Vector3?)basis.MultiplyPoint3x4(root.transform.TransformPoint(view.vector3Value));
        }
    }

    private static long TextureSize(Texture source, out int width, out int height)
    {
        width = source ? source.width : 1;
        height = source ? source.height : 1;
        float scale = Mathf.Min(1, 4096f / Mathf.Max(width, height));
        width = Mathf.Max(1, Mathf.RoundToInt(width * scale));
        height = Mathf.Max(1, Mathf.RoundToInt(height * scale));
        return (long)width * height;
    }

    private static byte[] Encode(Pixels material, int width, int height)
    {
        var texture = new Texture2D(width, height, TextureFormat.RGBA32, false);
        try
        {
            if (material.Source)
            {
                var previous = RenderTexture.active;
                var target = RenderTexture.GetTemporary(width, height, 0, RenderTextureFormat.ARGB32, RenderTextureReadWrite.sRGB);
                try
                {
                    Graphics.Blit(material.Source, target);
                    RenderTexture.active = target;
                    texture.ReadPixels(new Rect(0, 0, width, height), 0, 0);
                }
                finally { RenderTexture.active = previous; RenderTexture.ReleaseTemporary(target); }
            }
            else texture.SetPixel(0, 0, Color.white);
            if (material.Tint != Color.white)
            {
                var colors = texture.GetPixels32();
                for (int i = 0; i < colors.Length; i++) colors[i] = (Color)colors[i] * material.Tint;
                texture.SetPixels32(colors);
            }
            texture.Apply(false);
            return texture.EncodeToPNG();
        }
        finally { Object.DestroyImmediate(texture); }
    }

    private static BinaryWriter Writer(ZipArchive zip, string name) =>
        new BinaryWriter(zip.CreateEntry(name, CompressionLevel.Fastest).Open());
    private static void Int(BinaryWriter output, int value) => output.Write(IPAddress.HostToNetworkOrder(value));
    private static void Float(BinaryWriter output, float value) => Int(output, BitConverter.SingleToInt32Bits(value));
    private static void Weight(BinaryWriter output, int index, float weight)
    {
        output.Write(IPAddress.HostToNetworkOrder((short)(index + 6)));
        Float(output, weight);
    }
    private static void PointData(BinaryWriter output, Vector3 value)
    {
        Float(output, value.x);
        Float(output, value.y);
        Float(output, value.z);
    }
}

