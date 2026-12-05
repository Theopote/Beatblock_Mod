package com.beatblock.client.render;

import com.beatblock.client.render.SelectionGreedyMeshCache.MergedQuad;
import java.util.List;
import java.util.Set;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 将方块选区视为体素集合，复用 {@link SelectionGreedyMeshCache} 缓存的贪婪合并面片，
 * 绘制半透明填充与轮廓线，避免每帧重复计算网格。
 */
public final class SelectionVoxelGreedyMesher {

	private static final float FACE_EPS = 0.002f;

	private SelectionVoxelGreedyMesher() {}

	public static void render(
			Set<BlockPos> selected,
			Vec3d cam,
			MatrixStack matrices,
			@org.jspecify.annotations.Nullable VertexConsumer lineBuffer,
			@org.jspecify.annotations.Nullable VertexConsumer fillBuffer,
			boolean wantFill,
			double maxDistSq,
			int outlineArgb,
			float lineWidth,
			float fillR,
			float fillG,
			float fillB,
			float fillA) {
		if (selected == null || selected.isEmpty()) {
			return;
		}
		List<MergedQuad> quads = SelectionGreedyMeshCache.getOrBuild(selected);
		if (quads.isEmpty()) {
			return;
		}

		matrices.push();
		Matrix4f mat = matrices.peek().getPositionMatrix();
		Matrix3f nmat = matrices.peek().getNormalMatrix();

		// 先写完所有线段再写填充，避免 Immediate 模式下 LINES 与 debugFilledBox 交错导致缓冲错误
		if (lineBuffer != null) {
			for (MergedQuad q : quads) {
				emitCachedQuad(q, cam, mat, nmat, lineBuffer, null, false, maxDistSq,
						outlineArgb, lineWidth, fillR, fillG, fillB, fillA);
			}
		}
		if (wantFill && fillBuffer != null) {
			for (MergedQuad q : quads) {
				emitCachedQuad(q, cam, mat, nmat, null, fillBuffer, true, maxDistSq,
						outlineArgb, lineWidth, fillR, fillG, fillB, fillA);
			}
		}

		matrices.pop();
	}

	private static void emitCachedQuad(
			MergedQuad q,
			Vec3d cam,
			Matrix4f mat,
			Matrix3f nmat,
			@org.jspecify.annotations.Nullable VertexConsumer lines,
			@org.jspecify.annotations.Nullable VertexConsumer fill,
			boolean wantFill,
			double maxDistSq,
			int outlineArgb,
			float lineWidth,
			float fr, float fg, float fb, float fa) {
		switch (q.face()) {
			case UP, DOWN -> {
				boolean isUp = q.face() == net.minecraft.util.math.Direction.UP;
				double cx = (q.u0() + q.u1()) * 0.5;
				double cz = (q.v0() + q.v1()) * 0.5;
				if (cam.squaredDistanceTo(cx, q.plane(), cz) > maxDistSq) return;
				float x0 = (float) (q.u0() - cam.x);
				float x1 = (float) (q.u1() - cam.x);
				float z0 = (float) (q.v0() - cam.z);
				float z1 = (float) (q.v1() - cam.z);
				float y = (float) (q.plane() + (isUp ? FACE_EPS : -FACE_EPS) - cam.y);
				float ny = isUp ? 1f : -1f;
				if (wantFill && fill != null) {
					if (isUp) {
						emitQuad(fill, mat, nmat, x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1, 0f, ny, 0f, fr, fg, fb, fa);
					} else {
						emitQuad(fill, mat, nmat, x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0, 0f, ny, 0f, fr, fg, fb, fa);
					}
				}
				if (lines != null) {
					emitRectOutline(lines, mat, outlineArgb, lineWidth, x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1);
				}
			}
			case EAST, WEST -> {
				int xSign = q.face() == net.minecraft.util.math.Direction.EAST ? 1 : -1;
				double cx = q.plane() + 0.5 * xSign;
				double cy = (q.v0() + q.v1()) * 0.5;
				double cz = (q.u0() + q.u1()) * 0.5;
				if (cam.squaredDistanceTo(cx, cy, cz) > maxDistSq) return;
				float x = (float) (q.plane() + (xSign > 0 ? FACE_EPS : -FACE_EPS) - cam.x);
				float z0 = (float) (q.u0() - cam.z);
				float z1 = (float) (q.u1() - cam.z);
				float y0 = (float) (q.v0() - cam.y);
				float y1 = (float) (q.v1() - cam.y);
				float nx = xSign > 0 ? 1f : -1f;
				if (wantFill && fill != null) {
					if (xSign > 0) {
						emitQuad(fill, mat, nmat, x, y0, z0, x, y0, z1, x, y1, z1, x, y1, z0, nx, 0f, 0f, fr, fg, fb, fa);
					} else {
						emitQuad(fill, mat, nmat, x, y0, z0, x, y1, z0, x, y1, z1, x, y0, z1, nx, 0f, 0f, fr, fg, fb, fa);
					}
				}
				if (lines != null) {
					emitRectOutline(lines, mat, outlineArgb, lineWidth, x, y0, z0, x, y0, z1, x, y1, z1, x, y1, z0);
				}
			}
			case SOUTH, NORTH -> {
				int zSign = q.face() == net.minecraft.util.math.Direction.SOUTH ? 1 : -1;
				double cx = (q.u0() + q.u1()) * 0.5;
				double cy = (q.v0() + q.v1()) * 0.5;
				double cz = q.plane() + 0.5 * zSign;
				if (cam.squaredDistanceTo(cx, cy, cz) > maxDistSq) return;
				float z = (float) (q.plane() + (zSign > 0 ? FACE_EPS : -FACE_EPS) - cam.z);
				float x0 = (float) (q.u0() - cam.x);
				float x1 = (float) (q.u1() - cam.x);
				float y0 = (float) (q.v0() - cam.y);
				float y1 = (float) (q.v1() - cam.y);
				float nz = zSign > 0 ? 1f : -1f;
				if (wantFill && fill != null) {
					if (zSign > 0) {
						emitQuad(fill, mat, nmat, x0, y0, z, x1, y0, z, x1, y1, z, x0, y1, z, 0f, 0f, nz, fr, fg, fb, fa);
					} else {
						emitQuad(fill, mat, nmat, x0, y0, z, x0, y1, z, x1, y1, z, x1, y0, z, 0f, 0f, nz, fr, fg, fb, fa);
					}
				}
				if (lines != null) {
					emitRectOutline(lines, mat, outlineArgb, lineWidth, x0, y0, z, x1, y0, z, x1, y1, z, x0, y1, z);
				}
			}
		}
	}

	private static void emitQuad(
			VertexConsumer buf,
			Matrix4f m,
			Matrix3f nmat,
			float x0, float y0, float z0,
			float x1, float y1, float z1,
			float x2, float y2, float z2,
			float x3, float y3, float z3,
			float nx, float ny, float nz,
			float r, float g, float b, float a) {
		Vector3f nn = new Vector3f(nx, ny, nz);
		nmat.transform(nn);
		buf.vertex(m, x0, y0, z0).color(r, g, b, a).normal(nn.x, nn.y, nn.z);
		buf.vertex(m, x1, y1, z1).color(r, g, b, a).normal(nn.x, nn.y, nn.z);
		buf.vertex(m, x2, y2, z2).color(r, g, b, a).normal(nn.x, nn.y, nn.z);
		buf.vertex(m, x3, y3, z3).color(r, g, b, a).normal(nn.x, nn.y, nn.z);
	}

	private static void emitRectOutline(
			VertexConsumer buf,
			Matrix4f mat,
			int argb,
			float lineWidth,
			float ax, float ay, float az,
			float bx, float by, float bz,
			float cx, float cy, float cz,
			float dx, float dy, float dz) {
		float ca = ((argb >>> 24) & 255) / 255f;
		float cr = ((argb >>> 16) & 255) / 255f;
		float cg = ((argb >>> 8) & 255) / 255f;
		float cb = (argb & 255) / 255f;
		emitLine(buf, mat, cr, cg, cb, ca, lineWidth, ax, ay, az, bx, by, bz);
		emitLine(buf, mat, cr, cg, cb, ca, lineWidth, bx, by, bz, cx, cy, cz);
		emitLine(buf, mat, cr, cg, cb, ca, lineWidth, cx, cy, cz, dx, dy, dz);
		emitLine(buf, mat, cr, cg, cb, ca, lineWidth, dx, dy, dz, ax, ay, az);
	}

	private static void emitLine(
			VertexConsumer buf,
			Matrix4f mat,
			float cr, float cg, float cb, float ca,
			float lineWidth,
			float x0, float y0, float z0,
			float x1, float y1, float z1) {
		buf.vertex(mat, x0, y0, z0).color(cr, cg, cb, ca).normal(0f, 1f, 0f).lineWidth(lineWidth);
		buf.vertex(mat, x1, y1, z1).color(cr, cg, cb, ca).normal(0f, 1f, 0f).lineWidth(lineWidth);
	}
}
