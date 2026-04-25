package com.projectpi.bookingservice.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@Service
public class QrCodeService {

    private static final int DEFAULT_SIZE = 300;

    /**
     * Generates a QR code PNG at the default size (300×300).
     */
    public byte[] generateQrPng(String content) throws WriterException, IOException {
        return generateQrPng(content, DEFAULT_SIZE);
    }

    /**
     * Generates a QR code PNG at a custom size.
     *
     * @param content  string to encode
     * @param size     pixel width and height of the output image
     */
    public byte[] generateQrPng(String content, int size) throws WriterException, IOException {
        Map<EncodeHintType, Object> hints = new HashMap<>();
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H);
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");

        QRCodeWriter writer = new QRCodeWriter();
        BitMatrix matrix = writer.encode(content, BarcodeFormat.QR_CODE, size, size, hints);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(matrix, "PNG", out);
        return out.toByteArray();
    }

    /**
     * Builds the canonical QR content string for a ticket.
     * Format: TICKET:{id}|BOOKING:{id}|SEAT:{seat}|ISSUED:{datetime}
     */
    public static String buildQrContent(String ticketId, String bookingId,
                                        String seatNumber, String issuedAt) {
        return "TICKET:" + ticketId
                + "|BOOKING:" + bookingId
                + "|SEAT:" + seatNumber
                + "|ISSUED:" + issuedAt;
    }
}