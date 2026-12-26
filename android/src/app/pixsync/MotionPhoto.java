package app.pixsync;

import java.io.*;

/**
 * Android's Motion Photo format 1.0: a JPEG carrying a small XMP note, with the video appended.
 * The iPhone sends JPEG bytes followed by the video; only the note has to be added here.
 */
final class MotionPhoto {
    static void writeHead(OutputStream out, byte[] b, int off, int len, long videoLength, String mime) throws IOException {
        int end = off + len;
        if (len < 4 || (b[off] & 255) != 0xFF || (b[off + 1] & 255) != 0xD8) throw new IOException("Not a JPEG");
        // The note goes after the JFIF and Exif blocks, which readers expect first.
        int at = off + 2;
        while (at + 10 <= end && (b[at] & 255) == 0xFF) {
            int marker = b[at + 1] & 255;
            int size = ((b[at + 2] & 255) << 8) | (b[at + 3] & 255);
            boolean exif = marker == 0xE1 && b[at + 4] == 'E' && b[at + 5] == 'x' && b[at + 6] == 'i' && b[at + 7] == 'f';
            if ((marker != 0xE0 && !exif) || at + 2 + size > end) break;
            at += 2 + size;
        }
        out.write(b, off, at - off);
        out.write(segment(videoLength, "video/quicktime".equals(mime) ? mime : "video/mp4"));
        out.write(b, at, end - at);
    }

    private static byte[] segment(long videoLength, String mime) throws IOException {
        String xmp = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                + "<rdf:Description rdf:about=\"\" xmlns:Camera=\"http://ns.google.com/photos/1.0/camera/\""
                + " xmlns:Container=\"http://ns.google.com/photos/1.0/container/\""
                + " xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\""
                + " Camera:MotionPhoto=\"1\" Camera:MotionPhotoVersion=\"1\" Camera:MotionPhotoPresentationTimestampUs=\"-1\">"
                + "<Container:Directory><rdf:Seq>"
                + "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"image/jpeg\" Item:Semantic=\"Primary\" Item:Length=\"0\" Item:Padding=\"0\"/></rdf:li>"
                + "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"" + mime + "\" Item:Semantic=\"MotionPhoto\" Item:Length=\"" + videoLength + "\"/></rdf:li>"
                + "</rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>";
        byte[] head = "http://ns.adobe.com/xap/1.0/\0".getBytes("UTF-8"), body = xmp.getBytes("UTF-8");
        int size = 2 + head.length + body.length;
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        s.write(0xFF);
        s.write(0xE1);
        s.write(size >> 8);
        s.write(size & 255);
        s.write(head);
        s.write(body);
        return s.toByteArray();
    }
}
