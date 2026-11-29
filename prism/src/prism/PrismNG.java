//==============================================================================
//
//	Copyright (c) 2015-
//	Authors:
//	* Joachim Klein <klein@tcs.inf.tu-dresden.de (TU Dresden)
//	* Dave Parker <d.a.parker@cs.bham.ac.uk> (University of Birmingham/Oxford)
//
//------------------------------------------------------------------------------
//
//	This file is part of PRISM.
//
//	PRISM is free software; you can redistribute it and/or modify
//	it under the terms of the GNU General Public License as published by
//	the Free Software Foundation; either version 2 of the License, or
//	(at your option) any later version.
//
//	PRISM is distributed in the hope that it will be useful,
//	but WITHOUT ANY WARRANTY; without even the implied warranty of
//	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
//	GNU General Public License for more details.
//
//	You should have received a copy of the GNU General Public License
//	along with PRISM; if not, write to the Free Software Foundation,
//	Inc., 59 Temple Place, Suite 330, Boston, MA  02111-1307  USA
//
//==============================================================================

package prism;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A server for running PRISM in a persistent JVM ({@code prism -ng}),
 * so that repeated command-line runs avoid the cost of starting Java.
 * Runs are made with the {@code ngprism} client, and are executed one at a time.
 * <br/>
 * The server speaks the protocol of Nailgun (version 0.9), so that the
 * existing {@code ngprism} client can be used unchanged. Unlike Nailgun,
 * it does not need a Java security manager (removed in JDK 24) to catch
 * calls to {@code System.exit}: instead, code that would exit the JVM
 * calls {@link #exit(int)}, which, within the server, ends just the current run.
 */
public class PrismNG
{
	/** Default port, as for Nailgun (and used by the ngprism client) */
	public static final int DEFAULT_PORT = 2113;

	/**
	 * The name of the environment variable that can be used
	 * to override the default main class (PrismCL).
	 */
	private final static String envNameNGMainClass = "NG_MAINCLASS";

	/** Name of the environment variable giving the port (also used by the ngprism client) */
	public final static String envNamePort = "NAILGUN_PORT";

	/** The command sent by the client for "ngprism stop" */
	private static final String CMD_STOP = "ng-stop";

	// Chunk types in the Nailgun protocol
	private static final byte CHUNK_ARG = 'A';
	private static final byte CHUNK_LONGARG = 'L';
	private static final byte CHUNK_ENV = 'E';
	private static final byte CHUNK_DIR = 'D';
	private static final byte CHUNK_CMD = 'C';
	private static final byte CHUNK_STDIN = '0';
	private static final byte CHUNK_STDOUT = '1';
	private static final byte CHUNK_STDERR = '2';
	private static final byte CHUNK_STDIN_EOF = '.';
	private static final byte CHUNK_SENDINPUT = 'S';
	private static final byte CHUNK_HEARTBEAT = 'H';
	private static final byte CHUNK_EXIT = 'X';

	/** Are we running as a server? */
	private static volatile boolean serverMode = false;

	/** Environment of the client for the current (or last) run */
	private static volatile Map<String, String> clientEnv = null;

	/** Number of the current (or last) client run, in server mode */
	private static volatile int runNumber = 0;

	/** Has the current run reached a timeout (-timeout)? */
	private static volatile boolean timedOut = false;

	/** The server's socket */
	private static ServerSocket serverSocket = null;

	/** Is the server stopping? */
	private static volatile boolean stopping = false;

	/** Lock so that only one run happens at a time */
	private static final Object runLock = new Object();

	// Standard streams, redirected to the client during a run
	private static SwitchableOutputStream switchableOut;
	private static SwitchableOutputStream switchableErr;
	private static SwitchableInputStream switchableIn;

	/**
	 * Get the number of the current client run, in server mode,
	 * e.g. so that a timeout from an earlier run can be ignored.
	 */
	public static int getRunNumber()
	{
		return runNumber;
	}

	/**
	 * Note that a timeout (-timeout) was reached in the server, for the run numbered {@code run}.
	 * The run cannot be stopped, but its exit status will be 1.
	 * Returns false (and does nothing) if that run has already finished.
	 */
	public static boolean notifyTimeout(int run)
	{
		if (run != runNumber) {
			return false;
		}
		timedOut = true;
		return true;
	}

	/**
	 * Error thrown by {@link #exit(int)} within the server, to end the current run.
	 * It is an {@code Error}, rather than an {@code Exception},
	 * so that it is not caught by code that catches exceptions in general.
	 */
	public static class ExitRequest extends Error
	{
		private static final long serialVersionUID = 1L;
		private final int status;

		public ExitRequest(int status)
		{
			super("Exit with status " + status, null, false, false);
			this.status = status;
		}

		public int getStatus()
		{
			return status;
		}
	}

	/**
	 * Are we running within the server?
	 */
	public static boolean isServerMode()
	{
		return serverMode;
	}

	/**
	 * Exit with the given status: within the server, this ends the current run
	 * (by throwing an {@link ExitRequest}); otherwise, it calls {@code System.exit}.
	 */
	public static void exit(int status)
	{
		if (serverMode) {
			throw new ExitRequest(status);
		}
		System.exit(status);
	}

	/**
	 * Modifies the environment of the ProcessBuilder by adding the environment
	 * variables passed by the client.
	 * <br/>
	 * If we are not running in the server, this is a no-op.
	 */
	public static void setupChildProcessEnvironment(ProcessBuilder builder)
	{
		Map<String, String> env = clientEnv;
		if (env == null)
			return;
		builder.environment().putAll(env);
	}

	/**
	 * Get the port to use for the server, if none is specified:
	 * from the environment variable NAILGUN_PORT if set, otherwise the default.
	 */
	public static int getDefaultPort() throws PrismException
	{
		String portString = System.getenv(envNamePort);
		if (portString == null || portString.isEmpty()) {
			return DEFAULT_PORT;
		}
		return parsePort(portString, "environment variable " + envNamePort);
	}

	/**
	 * Parse a port number (from {@code source}, for error messages).
	 */
	private static int parsePort(String portString, String source) throws PrismException
	{
		try {
			int port = Integer.parseInt(portString.trim());
			if (port > 0 && port <= 65535) {
				return port;
			}
		} catch (NumberFormatException e) {
			// fall through
		}
		throw new PrismException("Invalid port \"" + portString + "\" in " + source);
	}

	/**
	 * Run the server on the given port (on the local host only).
	 * This only returns if the server fails to start.
	 */
	public static void runServer(int port) throws IOException
	{
		serverSocket = new ServerSocket(port, 50, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }));
		// (IPv4 explicitly, since ngprism connects to 127.0.0.1)
		serverMode = true;
		// Install standard streams that can be redirected to a client
		switchableOut = new SwitchableOutputStream(System.out);
		switchableErr = new SwitchableOutputStream(System.err);
		switchableIn = new SwitchableInputStream(System.in);
		System.setOut(new PrintStream(switchableOut, true));
		System.setErr(new PrintStream(switchableErr, true));
		System.setIn(switchableIn);
		System.out.println("PRISM server listening on port " + serverSocket.getLocalPort() + "...");
		while (true) {
			Socket socket;
			try {
				socket = serverSocket.accept();
			} catch (IOException e) {
				if (stopping) {
					// Socket closed by "ngprism stop": the JVM is about to exit
					return;
				}
				throw e;
			}
			Thread thread = new Thread(() -> handleConnection(socket), "PrismNG-connection");
			thread.setDaemon(true);
			thread.start();
		}
	}

	/**
	 * Handle a connection from a client.
	 */
	private static void handleConnection(Socket socket)
	{
		try (Socket s = socket) {
			s.setTcpNoDelay(true);
			DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
			ChunkWriter writer = new ChunkWriter(new DataOutputStream(new BufferedOutputStream(s.getOutputStream())));
			// Read arguments, environment, working directory and command
			List<String> args = new ArrayList<>();
			Map<String, String> env = new HashMap<>();
			String dir = null;
			String command = null;
			ByteArrayOutputStream longArg = null;
			while (command == null) {
				int len = in.readInt();
				byte type = in.readByte();
				byte[] data = new byte[len];
				in.readFully(data);
				String text = new String(data, StandardCharsets.UTF_8);
				switch (type) {
				case CHUNK_ARG:
					args.add(text);
					break;
				case CHUNK_LONGARG:
					// One or more chunks, ended by an empty one
					if (longArg == null) {
						longArg = new ByteArrayOutputStream();
					}
					if (len > 0) {
						longArg.write(data);
					} else {
						args.add(new String(longArg.toByteArray(), StandardCharsets.UTF_8));
						longArg = null;
					}
					break;
				case CHUNK_ENV:
					int eq = text.indexOf('=');
					if (eq > 0) {
						env.put(text.substring(0, eq), text.substring(eq + 1));
					}
					break;
				case CHUNK_DIR:
					dir = text;
					break;
				case CHUNK_CMD:
					command = text;
					break;
				case CHUNK_HEARTBEAT:
					break;
				default:
					// Unexpected chunk type: give up on this connection
					return;
				}
			}
			// "ngprism stop": stop the server, even if a run is in progress.
			// Release the port before replying, so that a new server can start straight away.
			if (CMD_STOP.equals(command)) {
				stopping = true;
				serverSocket.close();
				writer.sendExit(0);
				System.exit(0);
			}
			// Read further input from the client (stdin, heartbeats) in a separate thread
			ClientInputStream clientIn = new ClientInputStream(writer);
			Thread reader = new Thread(() -> clientIn.readChunks(in), "PrismNG-input");
			reader.setDaemon(true);
			reader.start();
			// Do the run, once any other run has finished
			int status;
			synchronized (runLock) {
				status = run(args.toArray(new String[0]), env, dir, writer, clientIn);
			}
			writer.sendExit(status);
		} catch (IOException e) {
			// Connection problem (e.g. the client has been killed): nothing more to do
		}
	}

	/**
	 * Do a single run for a client, with the standard streams redirected to it,
	 * and return the exit status.
	 */
	private static int run(String[] args, Map<String, String> env, String dir, ChunkWriter writer, InputStream clientIn)
	{
		PrintStream out = System.out;
		PrintStream err = System.err;
		switchableOut.setTarget(new ClientOutputStream(writer, CHUNK_STDOUT));
		switchableErr.setTarget(new ClientOutputStream(writer, CHUNK_STDERR));
		switchableIn.setTarget(clientIn);
		clientEnv = env;
		runNumber++;
		timedOut = false;
		int status = 0;
		try {
			Prism.setWorkingDirectory(dir);
			runMain(args);
		} catch (ExitRequest e) {
			status = e.getStatus();
		} catch (PrismException e) {
			err.println("PrismNG: " + e.getMessage());
			status = 1;
		} catch (Throwable e) {
			e.printStackTrace(err);
			status = 1;
		} finally {
			if (timedOut && status == 0) {
				status = 1;
			}
			out.flush();
			err.flush();
			switchableOut.resetTarget();
			switchableErr.resetTarget();
			switchableIn.resetTarget();
		}
		return status;
	}

	/**
	 * Call the main method for a run: by default {@code PrismCL.main()},
	 * or that of the class named in the environment variable NG_MAINCLASS
	 * (of the server, not the client).
	 */
	private static void runMain(String[] args) throws PrismException, Throwable
	{
		String ngMainClass = System.getenv(envNameNGMainClass);
		if (ngMainClass == null) {
			// default: start a PRISM command-line instance
			PrismCL.main(args);
			return;
		}
		Method m;
		try {
			Class<?> clazz = PrismNG.class.getClassLoader().loadClass(ngMainClass);
			m = clazz.getMethod("main", String[].class);
		} catch (ClassNotFoundException e) {
			throw new PrismException("Can not find class '" + ngMainClass + "' (from environment variable " + envNameNGMainClass + ")");
		} catch (NoSuchMethodException e) {
			throw new PrismException("Class '" + ngMainClass + "' (from environment variable " + envNameNGMainClass + ") does not have a suitable main method");
		}
		try {
			m.invoke(null, new Object[] { args });
		} catch (InvocationTargetException e) {
			// Pass on whatever the main method threw (including an ExitRequest)
			throw e.getCause();
		} catch (IllegalAccessException e) {
			throw new PrismException("Can not invoke main method of class '" + ngMainClass + "': " + e.getMessage());
		}
	}

	/**
	 * Sends chunks to the client. Writes are synchronised, since output
	 * and requests for input may come from different threads.
	 * Once the connection fails (e.g. the client has been killed),
	 * further writes are silently ignored, so that the run can finish.
	 */
	private static class ChunkWriter
	{
		private final DataOutputStream out;
		private boolean broken = false;

		ChunkWriter(DataOutputStream out)
		{
			this.out = out;
		}

		synchronized void send(byte type, byte[] data, int off, int len)
		{
			if (broken)
				return;
			try {
				out.writeInt(len);
				out.writeByte(type);
				out.write(data, off, len);
				out.flush();
			} catch (IOException e) {
				broken = true;
			}
		}

		void sendExit(int status)
		{
			byte[] data = (status + "\n").getBytes(StandardCharsets.US_ASCII);
			send(CHUNK_EXIT, data, 0, data.length);
		}
	}

	/**
	 * Output stream sending data to the client as stdout or stderr chunks.
	 */
	private static class ClientOutputStream extends OutputStream
	{
		private final ChunkWriter writer;
		private final byte type;

		ClientOutputStream(ChunkWriter writer, byte type)
		{
			this.writer = writer;
			this.type = type;
		}

		@Override
		public void write(int b)
		{
			write(new byte[] { (byte) b }, 0, 1);
		}

		@Override
		public void write(byte[] b, int off, int len)
		{
			if (len > 0) {
				writer.send(type, b, off, len);
			}
		}
	}

	/**
	 * Input stream reading the client's stdin: data is requested from the client
	 * (with a "send input" chunk) when needed, and passed on by {@link #readChunks}.
	 */
	private static class ClientInputStream extends InputStream
	{
		private final ChunkWriter writer;
		private byte[] buffer = new byte[0];
		private int pos = 0;
		private boolean eof = false;
		private boolean requested = false;

		ClientInputStream(ChunkWriter writer)
		{
			this.writer = writer;
		}

		/**
		 * Read chunks from the client until it closes the connection.
		 */
		void readChunks(DataInputStream in)
		{
			try {
				while (true) {
					int len = in.readInt();
					byte type = in.readByte();
					byte[] data = new byte[len];
					in.readFully(data);
					if (type == CHUNK_STDIN) {
						supply(data);
					} else if (type == CHUNK_STDIN_EOF) {
						endOfInput();
					}
					// Ignore anything else (heartbeats)
				}
			} catch (EOFException e) {
				// Client closed the connection
			} catch (IOException e) {
				// Connection problem
			}
			endOfInput();
		}

		private synchronized void supply(byte[] data)
		{
			byte[] rest = new byte[buffer.length - pos + data.length];
			System.arraycopy(buffer, pos, rest, 0, buffer.length - pos);
			System.arraycopy(data, 0, rest, buffer.length - pos, data.length);
			buffer = rest;
			pos = 0;
			requested = false;
			notifyAll();
		}

		private synchronized void endOfInput()
		{
			eof = true;
			notifyAll();
		}

		/** Wait until there is data or end of input; return false at end of input. */
		private boolean waitForData() throws IOException
		{
			while (pos >= buffer.length && !eof) {
				if (!requested) {
					requested = true;
					writer.send(CHUNK_SENDINPUT, new byte[0], 0, 0);
				}
				try {
					wait();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IOException("Interrupted while reading input");
				}
			}
			return pos < buffer.length;
		}

		@Override
		public synchronized int read() throws IOException
		{
			if (!waitForData())
				return -1;
			return buffer[pos++] & 0xff;
		}

		@Override
		public synchronized int read(byte[] b, int off, int len) throws IOException
		{
			if (len == 0)
				return 0;
			if (!waitForData())
				return -1;
			int n = Math.min(len, buffer.length - pos);
			System.arraycopy(buffer, pos, b, off, n);
			pos += n;
			return n;
		}

		@Override
		public synchronized int available()
		{
			return buffer.length - pos;
		}
	}

	/**
	 * Output stream that passes everything to a target that can be changed,
	 * used for System.out/err, so that output from any thread (and from code
	 * that keeps a reference to System.out) goes to the client during a run.
	 */
	private static class SwitchableOutputStream extends OutputStream
	{
		private final OutputStream original;
		private volatile OutputStream target;

		SwitchableOutputStream(OutputStream original)
		{
			this.original = original;
			this.target = original;
		}

		void setTarget(OutputStream target)
		{
			this.target = target;
		}

		void resetTarget()
		{
			this.target = original;
		}

		@Override
		public void write(int b) throws IOException
		{
			target.write(b);
		}

		@Override
		public void write(byte[] b, int off, int len) throws IOException
		{
			target.write(b, off, len);
		}

		@Override
		public void flush() throws IOException
		{
			target.flush();
		}
	}

	/**
	 * Input stream reading from a target that can be changed, used for System.in.
	 */
	private static class SwitchableInputStream extends InputStream
	{
		private final InputStream original;
		private volatile InputStream target;

		SwitchableInputStream(InputStream original)
		{
			this.original = original;
			this.target = original;
		}

		void setTarget(InputStream target)
		{
			this.target = target;
		}

		void resetTarget()
		{
			this.target = original;
		}

		@Override
		public int read() throws IOException
		{
			return target.read();
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException
		{
			return target.read(b, off, len);
		}

		@Override
		public int available() throws IOException
		{
			return target.available();
		}
	}
}
