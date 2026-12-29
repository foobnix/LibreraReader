package com.foobnix.ui2.fragment;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.MenuItem.OnMenuItemClickListener;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnLongClickListener;
import android.view.ViewGroup;
import android.view.ViewGroup.LayoutParams;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.util.Pair;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import com.cloudrail.si.interfaces.CloudStorage;
import com.cloudrail.si.types.CloudMetaData;
import com.foobnix.StringResponse;
import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.StringDB;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.android.utils.Views;
import com.foobnix.dao2.FileMeta;
import com.foobnix.drive.GFile;
import com.foobnix.model.AppData;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.pdf.info.Android6;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.Clouds;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.FileMetaComparators;
import com.foobnix.pdf.info.IMG;
import androidx.cardview.widget.CardView;
import com.foobnix.pdf.SlidingTabLayout;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.io.SearchCore;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.view.AlertDialogs;
import com.foobnix.pdf.info.view.Dialogs;
import com.foobnix.pdf.info.view.MyPopupMenu;
import com.foobnix.pdf.info.view.MyProgressBar;
import com.foobnix.pdf.info.widget.ShareDialog;
import com.foobnix.pdf.info.wrapper.PopupHelper;
import com.foobnix.pdf.search.view.AsyncProgressResultToastTask;
import com.foobnix.pdf.search.view.AsyncProgressTask;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.FileMetaCore;
import com.foobnix.ui2.MainTabs2;
import com.foobnix.ui2.adapter.DefaultListeners;
import com.foobnix.ui2.adapter.FileMetaAdapter;
import com.foobnix.ui2.fast.FastScrollRecyclerView;

import org.ebookdroid.BookType;
import org.ebookdroid.droids.FolderContext;
import org.ebookdroid.droids.MdContext;

import java.io.File;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@TargetApi(Build.VERSION_CODES.LOLLIPOP) public class BrowseFragment2 extends UIFragment<FileMeta> {

    public static final Pair<Integer, Integer> PAIR =
            new Pair<Integer, Integer>(R.string.folders, R.drawable.glyphicons_145_folder_open);
    public static final String EXTRA_INIT_PATH = "EXTRA_PATH";
    public static final String EXTRA_TYPE = "EXTRA_TYPE";
    public static final String EXTRA_TEXT = "EXTRA_TEXT";
    public static int TYPE_DEFAULT = 0;
    public static int TYPE_SELECT_FOLDER = 1;
    public static int TYPE_SELECT_FILE = 2;
    public static int TYPE_SELECT_FILE_OR_FOLDER = 4;

    public static int TYPE_CREATE_FILE = 3;
    public CloudStorage cloudStorage;
    FileMetaAdapter searchAdapter;
    HorizontalScrollView scroller;
    Map<String, Integer> rememberPos = new HashMap<String, Integer>();

    boolean isRestorePos = false;
    int itemsCount;

    int readCount;
    private LinearLayout paths;
    private TextView stub;
    private ImageView onListGrid, starIcon, onSort, starIconDir, sortOrder, createFolder, pasteFrom;
    private EditText editPath;
    private View pathContainer, onClose, onAction, openAsBook;
    private int fragmentType = TYPE_DEFAULT;
    private String fragmentText = "";
    private ResultResponse<String> onPositiveAction;
    OnClickListener onSelectAction = new OnClickListener() {

        @Override public void onClick(View v) {
            if (fragmentType == TYPE_SELECT_FOLDER) {

                if (ExtUtils.isExteralSD(BookCSS.get().dirLastPath) || new File(BookCSS.get().dirLastPath).canRead()) {
                    onPositiveAction.onResultRecive(BookCSS.get().dirLastPath);
                } else {
                    Toast.makeText(getContext(), R.string.incorrect_value, Toast.LENGTH_SHORT)
                         .show();
                }
            } else if (fragmentType == TYPE_SELECT_FILE) {
                onPositiveAction.onResultRecive(BookCSS.get().dirLastPath + "/" + editPath.getText());
            } else if (fragmentType == TYPE_SELECT_FILE_OR_FOLDER) {
                onPositiveAction.onResultRecive(editPath.getText()
                                                        .toString());
            } else if (fragmentType == TYPE_CREATE_FILE) {
                onPositiveAction.onResultRecive(BookCSS.get().dirLastPath + "/" + editPath.getText());
            }

        }
    };
    private ResultResponse<String> onCloseAction;
    OnClickListener onCloseButtonActoin = new OnClickListener() {

        @Override public void onClick(View v) {
            if (onCloseAction != null) {
                onCloseAction.onResultRecive("");
            }
        }
    };
    private ImageView openAsbookImage;

    public BrowseFragment2() {
        super();
    }

    public static BrowseFragment2 newInstance(Bundle bundle) {
        BrowseFragment2 br = new BrowseFragment2();
        br.setArguments(bundle);
        return br;
    }

    public static void sortItems(List<FileMeta> items) {
        if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_PATH) {
            Collections.sort(items, FileMetaComparators.BY_PATH_NUMBER);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_DATE) {
            Collections.sort(items, FileMetaComparators.BY_DATE);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_SIZE) {
            Collections.sort(items, FileMetaComparators.BY_SIZE);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_YEAR) {
            Collections.sort(items, FileMetaComparators.BR_BY_YEAR);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_NUMBER) {
            Collections.sort(items, FileMetaComparators.BR_BY_NUMBER1);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_PAGES) {
            Collections.sort(items, FileMetaComparators.BR_BY_PAGES);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_TITLE) {
            Collections.sort(items, FileMetaComparators.BR_BY_TITLE);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_EXT) {
            Collections.sort(items, FileMetaComparators.BR_BY_EXT);
        } else if (AppState.get().sortByBrowse == AppState.BR_SORT_BY_AUTHOR) {
            Collections.sort(items, FileMetaComparators.BR_BY_AUTHOR);
        }
        if (AppState.get().sortByReverse) {
            Collections.reverse(items);
        }
    }

    @Override public Pair<Integer, Integer> getNameAndIconRes() {
        return PAIR;
    }

    @Override public void onTintChanged() {
        TintUtil.setBackgroundFillColor(pathContainer, TintUtil.color);
        TintUtil.setBackgroundFillColor(onClose, TintUtil.color);
        TintUtil.setBackgroundFillColor(onAction, TintUtil.color);
        TintUtil.setTintImageWithAlpha(openAsbookImage, openAsBookInk());
        if (isOpenAsBookInHeader() && openAsBook != null) {
            openAsBook.findViewById(R.id.openAsBookBg).setBackground(openAsBookButton());
        }

    }

    /**
     * Where the header floats, the row offering the folder as a book belongs to it rather
     * than to the files: it is drawn on the tint, so its own marks are drawn on tint too.
     */
    private boolean isOpenAsBookInHeader() {
        return getId() == R.id.pager;
    }

    /** The button's own shape: a tinted round, and a tap ripple to match. */
    private static Drawable openAsBookButton() {
        GradientDrawable face = new GradientDrawable();
        face.setCornerRadius(Dips.DP_50);
        // On Ink the header is paper white, and the button on it a black ring on white
        if (isInk()) {
            face.setColor(Color.WHITE);
            face.setStroke(Dips.DP_1, Color.BLACK);
        } else {
            face.setColor(TintUtil.color);
            face.setAlpha(TintUtil.panelAlpha());
        }

        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(Dips.DP_50);
        mask.setColor(Color.WHITE);

        int ripple = isInk() ? Color.argb(60, 0, 0, 0) : Color.argb(60, 255, 255, 255);
        return new RippleDrawable(ColorStateList.valueOf(ripple), face, mask);
    }

    /** The folder path on the header: white on the tint, black on Ink's paper white. */
    private int pathInk() {
        return isInk() ? Color.BLACK : ContextCompat.getColor(requireContext(), R.color.white);
    }

    private static boolean isInk() {
        return AppState.get().appTheme == AppState.THEME_INK;
    }

    private int openAsBookInk() {
        if (isOpenAsBookInHeader()) {
            return isInk() ? Color.BLACK : Color.WHITE;
        }
        return getActivity() instanceof MainTabs2 ? TintUtil.getColorInDayNighth() :
                TintUtil.getColorInDayNighthBook();
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP) @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_browse2, container, false);

        Bundle arguments = getArguments();

        LOG.d("displayPath-start", AppState.get().displayPath);
        LOG.d("displayPath-start2", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));

        pathContainer = view.findViewById(R.id.pathContainer);
        View onCloseActionPaner = view.findViewById(R.id.onCloseActionPaner);
        onClose = view.findViewById(R.id.onClose);
        openAsBook = view.findViewById(R.id.openAsBook);
        openAsbookImage = (ImageView) view.findViewById(R.id.openAsbookImage);
        TintUtil.setTintImageWithAlpha(openAsbookImage, openAsBookInk());
        if (isOpenAsBookInHeader()) {
            // Not a card of the page but a button on the bar above it: a rounded shape in
            // the same tint the path is drawn in, ruled with a white edge, with the files
            // running on underneath.
            CardView card = (CardView) openAsBook;
            card.setRadius(0);
            card.setCardElevation(0);
            card.setUseCompatPadding(false);
            card.setCardBackgroundColor(Color.TRANSPARENT);
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
            lp.leftMargin = lp.rightMargin = Dips.DP_8;
            lp.topMargin = Dips.DP_4;
            lp.bottomMargin = Dips.DP_6;
            card.setLayoutParams(lp);
            view.findViewById(R.id.openAsBookBg).setBackground(openAsBookButton());
            // The card is only a holder now. Left as it is, the shadow it is lifted by
            // would be cast by the card's square edge around a round button.
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), v.getHeight() / 2f);
                }
            });
            card.setClipToOutline(true);
            ((TextView) view.findViewById(R.id.text1)).setTextColor(isInk() ? Color.BLACK : Color.WHITE);
            if (isInk()) {
                TintUtil.setTintImageNoAlpha((ImageView) view.findViewById(R.id.starIconDir), Color.BLACK);
            }
        }

        starIcon = (ImageView) view.findViewById(R.id.starIcon);
        starIconDir = (ImageView) view.findViewById(R.id.starIconDir);
        onSort = (ImageView) view.findViewById(R.id.onSort);
        sortOrder = (ImageView) view.findViewById(R.id.sortOrder);
        pasteFrom = (ImageView) view.findViewById(R.id.pasteFrom);

        bindOnGrantPanel(view.findViewById(R.id.layoutOnGrant));

        // The sort button says which way round the list runs; a long press turns it round.
        onSort.setOnLongClickListener(new OnLongClickListener() {

            @Override public boolean onLongClick(View v) {
                AppState.get().sortByReverse = !AppState.get().sortByReverse;
                onSort.setImageResource(PopupHelper.sortIcon(!AppState.get().sortByReverse));
                populate();
                return true;
            }
        });
        sortOrder.setVisibility(View.GONE);

        openAsBook.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                File file = new File(AppState.get().displayPath, MdContext.SUMMARY_MD);
                if (file.isFile()) {
                    ExtUtils.openFile(getActivity(), new FileMeta(file.getPath()));
                } else {
                    File lxml =
                            FolderContext.genarateXML(searchAdapter.getItemsList(), AppState.get().displayPath, true);
                    ExtUtils.showDocumentWithoutDialog2(getActivity(), lxml);
                }
            }
        });
        openAsBook.setVisibility(View.GONE);

        onSort.setImageResource(PopupHelper.sortIcon(!AppState.get().sortByReverse));

        onSort.setContentDescription(getString(R.string.cd_sort_results));

        onAction = view.findViewById(R.id.onAction);
        editPath = (EditText) view.findViewById(R.id.editPath);

        fragmentType = TYPE_DEFAULT;
        if (arguments != null) {
            fragmentType = arguments.getInt(EXTRA_TYPE, TYPE_DEFAULT);
            fragmentText = arguments.getString(EXTRA_TEXT);
            editPath.setText(fragmentText);
        }

        onClose.setOnClickListener(onCloseButtonActoin);
        onAction.setOnClickListener(onSelectAction);

        createFolder = view.findViewById(R.id.createFolder);

        if (TYPE_DEFAULT == fragmentType) {
            editPath.setVisibility(View.GONE);
            onCloseActionPaner.setVisibility(View.GONE);
        }
        if (TYPE_SELECT_FOLDER == fragmentType) {
            editPath.setVisibility(View.VISIBLE);
            editPath.setEnabled(false);
            onCloseActionPaner.setVisibility(View.VISIBLE);

        }
        if (TYPE_SELECT_FILE == fragmentType) {
            editPath.setVisibility(View.VISIBLE);
            editPath.setEnabled(false);
            onCloseActionPaner.setVisibility(View.VISIBLE);
        }
        if (TYPE_CREATE_FILE == fragmentType) {
            editPath.setVisibility(View.VISIBLE);
            editPath.setEnabled(true);
            onCloseActionPaner.setVisibility(View.VISIBLE);
        }
        if (TYPE_SELECT_FILE_OR_FOLDER == fragmentType) {
            editPath.setVisibility(View.VISIBLE);
            editPath.setEnabled(false);
            onCloseActionPaner.setVisibility(View.VISIBLE);
        }

        View onBack = view.findViewById(R.id.onBack);
        recyclerView = (FastScrollRecyclerView) view.findViewById(R.id.recyclerView);

        paths = (LinearLayout) view.findViewById(R.id.paths);
        scroller = (HorizontalScrollView) view.findViewById(R.id.scroller);
        final View onHome = view.findViewById(R.id.onHome);
        onListGrid = (ImageView) view.findViewById(R.id.onListGrid);
        onListGrid.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                popupMenu(onListGrid);
            }
        });

        searchAdapter = new FileMetaAdapter();
        bindAdapter(searchAdapter);
        bindAuthorsSeriesAdapter(searchAdapter);

        onGridList();

        onHome.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                List<String> extFolders = ExtUtils.getAllExternalStorages(getActivity());

                MyPopupMenu menu = new MyPopupMenu(getActivity(), onHome);

                menu.getMenu()
                    .add(R.string.internal_storage)
                    .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                        @Override public boolean onMenuItemClick(MenuItem item) {
                            displayAnyPath(Environment.getExternalStorageDirectory()
                                                      .getPath());
                            return false;
                        }
                    })
                    .setIcon(R.drawable.ic_lf_folder);

                String pathDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                                  .getPath();
                if (new File(pathDownloads).isDirectory()) {
                    menu.getMenu()
                        .add(getString(R.string.internal_storage) + "/" + ExtUtils.getFileName(pathDownloads))
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {

                                displayAnyPath(pathDownloads);
                                return false;
                            }
                        })
                        .setIcon(R.drawable.ic_lf_folder);
                }

                for (final String info : extFolders) {

                    String name;

                    if (ExtUtils.isExteralSD(info)) {
                        name = ExtUtils.getExtSDDisplayName(getContext(), info);
                    } else {
                        name = new File(info).getName();
                    }

                    menu.getMenu()
                        .add(name)
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                displayAnyPath(info);
                                return false;
                            }
                        })
                        .setIcon(R.drawable.ic_lf_folder);

                }

                if (new File(BookCSS.get().downlodsPath).isDirectory()) {
                    menu.getMenu()
                        .add("Librera/" + getString(R.string.downloads))
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                displayAnyPath(BookCSS.get().downlodsPath);
                                return false;
                            }
                        })
                        .setIcon(R.drawable.ic_lf_folder);
                }
                if (AppSP.get().isEnableSync) {
                    menu.getMenu()
                        .add("Librera" + "/" + "Sync")
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {

                                displayAnyPath(AppProfile.SYNC_FOLDER_BOOKS.getPath());
                                return false;
                            }
                        })
                        .setIcon(R.drawable.ic_lf_folder);
                }

//                menu.getMenu().add(R.string.sync).setOnMenuItemClickListener(new OnMenuItemClickListener() {
//
//                    @Override
//                    public boolean onMenuItemClick(MenuItem item) {
//                        displayAnyPath(AppProfile.SYNC_FOLDER_ROOT.getPath());
//                        return false;
//                    }
//                }).setIcon(R.drawable.glyphicons_sync);

                // resources

                if (Build.VERSION.SDK_INT >= 21 && getActivity() instanceof MainTabs2) {
                    // the same folder handed over more than once is still one folder
                    Set<String> safs = new LinkedHashSet<>(StringDB.asList(BookCSS.get().pathSAF));

                    for (final String saf : safs) {
                        LOG.d("saf", saf);
                        if (TxtUtils.isEmpty(saf)) {
                            continue;
                        }
                        String fileName = DocumentsContract.getTreeDocumentId(Uri.parse(saf));
                        // With all files access the folder is opened as the folder it stands for,
                        // and named as one - Internal storage/Download/Books - rather than browsed
                        // through the picker's grant under its picker name, primary:Download/Books.
                        String filePath = Android6.canWrite(getActivity()) ? ExtUtils.getSafTreePath(saf) : null;
                        final String target = filePath != null ? filePath : saf;
                        menu.getMenu()
                            .add(filePath != null ? internalStorageLabel(filePath) : fileName)
                            .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                                @Override public boolean onMenuItemClick(MenuItem item) {
                                    displayAnyPath(target);
                                    return false;
                                }
                            })
                            .setOnMenuItemLongClickListener(new OnMenuItemClickListener() {

                                @Override public boolean onMenuItemClick(MenuItem item) {
                                    StringDB.delete(BookCSS.get().pathSAF, saf,
                                            (String db) -> BookCSS.get().pathSAF = db);
                                    return false;
                                }
                            })
                            .setIcon(R.drawable.ic_lf_storage);

                    }

                }

                // stars
                List<FileMeta> starFolders = AppData.get()
                                                    .getAllFavoriteFolders();
                List<String> names = new ArrayList<String>();
                for (FileMeta f : starFolders) {
                    names.add(f.getPath());
                }

                Collections.sort(names, String.CASE_INSENSITIVE_ORDER);

                for (final String info : names) {

                    String name;

                    if (ExtUtils.isExteralSD(info)) {
                        name = ExtUtils.getExtSDDisplayName(getContext(), info);
                    } else {
                        name = new File(info).getName();
                    }

                    menu.getMenu()
                        .add(name)
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                displayAnyPath(info);
                                return false;
                            }
                        })
                        .setIcon(R.drawable.glyphicons_150_folder_star);

                }

                if (Build.VERSION.SDK_INT >= 21 && getActivity() instanceof MainTabs2) {
                    menu.getMenu()
                        .add(R.string.add_resource)
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);

                                intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION//
                                                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION//
                                                | Intent.FLAG_GRANT_READ_URI_PERMISSION//
                                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION//
                                               );

                                ActivityCompat.startActivityForResult(getActivity(), intent,
                                        MainTabs2.REQUEST_CODE_ADD_RESOURCE, new Bundle());

                                return true;
                            }
                        })
                        .setIcon(R.drawable.ic_lf_storage_add);

                }

                if (AppsConfig.isCloudsEnable) {

                    menu.getMenu()
                        .add(R.string.dropbox)
                        .active(Clouds.get()
                                      .isDropbox())
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {

                                Clouds.get()
                                      .loginToDropbox(getActivity(), new Runnable() {

                                          @Override public void run() {
                                              displayAnyPath(Clouds.PREFIX_CLOUD_DROPBOX + "/");
                                          }
                                      });

                                return true;
                            }
                        })
                        .setIcon(R.drawable.dropbox);

                    menu.getMenu()
                        .add(R.string.google_drive)
                        .active(Clouds.get()
                                      .isGoogleDrive())
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                Clouds.get()
                                      .loginToGoogleDrive(getActivity(), new Runnable() {

                                          @Override public void run() {
                                              displayAnyPath(Clouds.PREFIX_CLOUD_GDRIVE + "/");
                                          }
                                      });

                                return true;
                            }
                        })
                        .setIcon(R.drawable.gdrive);

                    menu.getMenu()
                        .add(R.string.one_drive)
                        .active(Clouds.get()
                                      .isOneDrive())
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                Clouds.get()
                                      .loginToOneDrive(getActivity(), new Runnable() {

                                          @Override public void run() {
                                              displayAnyPath(Clouds.PREFIX_CLOUD_ONEDRIVE + "/");
                                          }
                                      });

                                return true;
                            }
                        })
                        .setIcon(R.drawable.onedrive);
                }

                menu.show();

            }
        });
        onBack.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                onBackAction();
            }
        });

        searchAdapter.setOnItemClickListener(new ResultResponse<FileMeta>() {

            @Override public boolean onResultRecive(FileMeta result) {
                if (recyclerView.getLayoutManager() instanceof LinearLayoutManager) {
                    int pos = ((LinearLayoutManager) recyclerView.getLayoutManager()).findFirstVisibleItemPosition();
                    rememberPos.put(AppState.get().displayPath, pos);
                    LOG.d("rememberPos LinearLayoutManager", AppState.get().displayPath, pos);
                } else if (recyclerView.getLayoutManager() instanceof StaggeredGridLayoutManager) {
                    int pos =
                            ((StaggeredGridLayoutManager) recyclerView.getLayoutManager()).findFirstVisibleItemPositions(
                                    null)[0];
                    rememberPos.put(AppState.get().displayPath, pos);
                    LOG.d("rememberPos StaggeredGridLayoutManager", AppState.get().displayPath, pos);
                }

                if (result.getCusType() != null && result.getCusType() == FileMetaAdapter.DISPLAY_TYPE_DIRECTORY) {
                    focusListAfterUpdate(0);
                    displayAnyPath(result.getPath());
                    if (fragmentType == TYPE_SELECT_FOLDER) {
                        editPath.setText(fragmentText);
                    }
                } else {
                    if (fragmentType == TYPE_DEFAULT) {
                        DefaultListeners.getOnItemClickListener(getActivity())
                                        .onResultRecive(result);
                    } else if (fragmentType == TYPE_SELECT_FILE) {
                        editPath.setText(ExtUtils.getFileName(result.getPath()));
                    } else if (fragmentType == TYPE_SELECT_FILE_OR_FOLDER) {
                        editPath.setText(result.getPath());
                    }

                }
                return false;
            }
        });

        searchAdapter.setOnItemLongClickListener(new ResultResponse<FileMeta>() {
            @Override public boolean onResultRecive(FileMeta result) {
                if (result.getCusType() != null && result.getCusType() == FileMetaAdapter.DISPLAY_TYPE_DIRECTORY) {
                    // displayAnyPath(result.getPath());
                    if (TxtUtils.isNotEmpty(TempHolder.get().copyFromPath)) {
                        ShareDialog.dirLongPress(getActivity(), result.getPath(), new Runnable() {

                            @Override public void run() {
                                resetFragment();
                            }
                        });
                    } else {
                        deleteFolderPopup(getActivity(), result.getPath());
                    }
                } else {
                    DefaultListeners.onLongClickChooser(getActivity(),searchAdapter).onResultRecive(result);

                }
                return false;
            }
        });

        onSort.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {

                List<String> names = Arrays.asList(//
                        getActivity().getString(R.string.by_date), //
                        getActivity().getString(R.string.publication_date), //
                        getActivity().getString(R.string.by_size), //
                        getActivity().getString(R.string.by_number_of_pages), //
                        getActivity().getString(R.string.by_file_name), //
                        getActivity().getString(R.string.by_title), //
                        getActivity().getString(R.string.by_author), //
                        getActivity().getString(R.string.by_number_in_serie), //
                        getActivity().getString(R.string.by_extension) //
                                                  );//

                final List<Integer> ids = Arrays.asList(//
                        AppState.BR_SORT_BY_DATE, //
                        AppState.BR_SORT_BY_YEAR, //
                        AppState.BR_SORT_BY_SIZE, //
                        AppState.BR_SORT_BY_PAGES, //
                        AppState.BR_SORT_BY_PATH, //
                        AppState.BR_SORT_BY_TITLE, //
                        AppState.BR_SORT_BY_AUTHOR, //
                        AppState.BR_SORT_BY_NUMBER, //
                        AppState.BR_SORT_BY_EXT//
                                                       );//

                MyPopupMenu menu = new MyPopupMenu(getActivity(), v);
                PopupHelper.addSortOrder(menu, !AppState.get().sortByReverse,
                        PopupHelper.sortName(names, ids, AppState.get().sortByBrowse), () -> {
                    AppState.get().sortByReverse = !AppState.get().sortByReverse;
                    onSort.setImageResource(PopupHelper.sortIcon(!AppState.get().sortByReverse));
                    populate();
                });
                for (int i = 0; i < names.size(); i++) {
                    String name = names.get(i);
                    final int j = i;
                    menu.getMenu()
                        .add(name)
                        .setIconSmall(AppState.get().sortByBrowse == ids.get(j) ? TintUtil.SORT_CURRENT_ICON : 0)
                        .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                            @Override public boolean onMenuItemClick(MenuItem item) {
                                AppState.get().sortByBrowse = ids.get(j);
                                populate();
                                return false;
                            }
                        });
                }
                menu.show();
            }
        });

        displayAnyPath(getInitPath());
        onTintChanged();

        MyProgressBar = (MyProgressBar) view.findViewById(R.id.MyProgressBarBrowse);
        MyProgressBar.setVisibility(View.GONE);
        TintUtil.setDrawableTint(MyProgressBar.getIndeterminateDrawable()
                                              .getCurrent(), Color.WHITE);

        final View bankSpace = view.findViewById(R.id.bankSpace);

        bankSpace.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                if (TxtUtils.isNotEmpty(TempHolder.get().copyFromPath)) {
                    ShareDialog.dirLongPress(getActivity(), AppState.get().displayPath, new Runnable() {

                        @Override public void run() {
                            resetFragment();
                        }
                    });
                }
            }
        });

        if (AppState.get().appTheme == AppState.THEME_DARK_OLED) {
            view.findViewById(R.id.openAsBookBg)
                .setBackgroundColor(Color.BLACK);

            if (fragmentType == TYPE_DEFAULT) {
                searchAdapter.tempValue2 = FileMetaAdapter.TEMP2_NONE;
            } else {
                searchAdapter.tempValue2 = FileMetaAdapter.TEMP2_RECENT_FROM_BOOK;
            }
        }

        createFolder.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {

                MyPopupMenu menu = new MyPopupMenu(getActivity(), v);

                boolean isStarFolder = AppDB.get()
                                            .isStarFolderByFiles(AppState.get().displayPath);
                if (!isStarFolder) {
                    menu.getMenu()
                        .add("★ "+getString(R.string.add_to_favorites))
                        .setOnMenuItemClickListener(item -> {
                            AppData.get()
                                   .addFavorite(new SimpleMeta(AppState.get().displayPath, System.currentTimeMillis()));
                            TempHolder.listHash++;

                            return false;
                        });
                } else {
                    menu.getMenu()
                        .add("☆ "+getString(R.string.remove_from_favorites))
                        //.add(R.string.remove_from_favorites)
                        .setOnMenuItemClickListener(item -> {
                            AppData.get().removeFavorite(AppState.get().displayPath);
                                   TempHolder.listHash++;

                            return false;
                        });
                }

                menu.getMenu()
                    .add(R.string.new_file_txt)
                    .setOnMenuItemClickListener(item -> {
                        AlertDialogs.editFileTxt(getActivity(), null, new File(AppState.get().displayPath),
                                new StringResponse() {
                                    @Override public boolean onResultRecive(String string) {
                                        //ExtUtils.openFile(getActivity(), new FileMeta(string));
                                        resetFragment();
                                        return false;
                                    }
                                });
                        return false;
                    });
                menu.getMenu()
                    .add(R.string.create_folder)
                    .setOnMenuItemClickListener(item -> {
                        AlertDialogs.showEditDialog(getActivity(), getString(R.string.create_folder),
                                getString(R.string.name), new StringResponse() {

                                    @Override public boolean onResultRecive(String string) {
                                        AppState.get().isDisplayAllFilesInFolder = true;
                                        File folder = new File(AppState.get().displayPath, string);
                                        LOG.d("create_folder", folder);
                                        if (!folder.mkdirs()) {
                                            Toast.makeText(getContext(), R.string.fail, Toast.LENGTH_SHORT)
                                                 .show();

                                            return false;
                                        }
                                        Toast.makeText(getContext(), R.string.success, Toast.LENGTH_SHORT)
                                             .show();
                                        populate();
                                        return true;
                                    }
                                });
                        return false;
                    });

                menu.getMenu()
                    .add(R.string.go_to_the_folder)
                    .setOnMenuItemClickListener(new OnMenuItemClickListener() {
                        @Override public boolean onMenuItemClick(MenuItem item) {
                            String displayPath1 = AppState.get().displayPath;

                            Dialogs.showEditDialog2(getActivity(), getString(R.string.go_to_the_folder), displayPath1,
                                    new ResultResponse<String>() {
                                        @Override public boolean onResultRecive(String path1) {
                                            displayAnyPath(path1);
                                            return false;
                                        }
                                    });
                            return false;
                        }
                    });
                menu.show();

            }
        });

        return view;
    }

    @Override public void onReviceOpenDir(String path) {
        displayAnyPath(path);
    }

    public String getInitPath() {
        try {
            String pathArgument = getArguments() != null ? getArguments().getString(EXTRA_INIT_PATH, null) : "";
            if (TxtUtils.isNotEmpty(pathArgument)) {
                return pathArgument;
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        String path =
                BookCSS.get().dirLastPath == null ? AppProfile.DOWNLOADS_DIR.getPath() : BookCSS.get().dirLastPath;
        if (ExtUtils.isExteralSD(path)) {
            return path;
        }
        if (new File(path).isDirectory()) {
            return path;
        }
        return AppProfile.DOWNLOADS_DIR.getPath();
    }

    @Override public List<FileMeta> prepareDataInBackground() {

        try {

            if (AppState.get().displayPath.startsWith(Clouds.PREFIX_CLOUD)) {
                cloudStorage = Clouds.get()
                                     .cloud(AppState.get().displayPath);
                String cloudPath = Clouds.getPath(AppState.get().displayPath);
                if (TxtUtils.isEmpty(cloudPath)) {
                    cloudPath = "/";
                }
                LOG.d("Open clound path", cloudPath);
                List<CloudMetaData> items = cloudStorage.getChildren(cloudPath);

                List<FileMeta> result = new ArrayList<FileMeta>();

                for (CloudMetaData cl : items) {
                    String path = cl.getPath();
                    String name = cl.getName();
                    Long modifiedAt = cl.getModifiedAt();
                    long size = cl.getSize();

                    LOG.d("CloudMetaData", path, name, modifiedAt, size, cl.getImageMetaData());

                    FileMeta meta = new FileMeta(Clouds.getPrefix(AppState.get().displayPath) + path);

                    if (cl.getFolder()) {
                        meta.setCusType(FileMetaAdapter.DISPLAY_TYPE_DIRECTORY);
                    }

                    meta.setTitle(name);
                    meta.setPathTxt(name);

                    meta.setSize(size);
                    meta.setSizeTxt(ExtUtils.readableFileSize(size));

                    if (modifiedAt != null) {
                        meta.setDate(modifiedAt);
                        meta.setDateTxt(ExtUtils.getDateFormat(modifiedAt));
                    }
                    meta.setState(FileMetaCore.STATE_FULL);

                    result.add(meta);
                }

                return result;
            }

            // By the folder being listed, not the one the browser started in: a chooser opened on a
            // storage folder and then walked to a folder on the device would otherwise read that
            // path as a document uri, find no children, and show an empty folder
            if (ExtUtils.isExteralSD(AppState.get().displayPath)) {

                List<FileMeta> items = new ArrayList<FileMeta>();

                Uri uri = Uri.parse(AppState.get().displayPath);

                ContentResolver contentResolver = getActivity().getContentResolver();
                Uri childrenUri = null;

                childrenUri = ExtUtils.getChildUri(getContext(), uri);

                if (childrenUri != null) {

                    LOG.d("newNode uri >> ", uri);
                    LOG.d("newNode childrenUri >> ", childrenUri);

                    // Only the columns a row actually shows are asked for: a document provider
                    // fills in every column it is given, and the storage behind it is slow.
                    Cursor childCursor = contentResolver.query(childrenUri, new String[]{ //
                                    Document.COLUMN_DISPLAY_NAME, //
                                    Document.COLUMN_DOCUMENT_ID, //
                                    Document.COLUMN_LAST_MODIFIED, //
                                    Document.COLUMN_MIME_TYPE, //
                                    Document.COLUMN_SIZE, //
                            }, //
                            null, null, null); //
                    final boolean isDisplayAll = AppState.get().isDisplayAllFilesInFolder;
                    try {
                        while (childCursor.moveToNext()) {
                            String COLUMN_DISPLAY_NAME = childCursor.getString(0);
                            String COLUMN_DOCUMENT_ID = childCursor.getString(1);
                            String COLUMN_LAST_MODIFIED = childCursor.getString(2);
                            String COLUMN_MIME_TYPE = childCursor.getString(3);
                            String COLUMN_SIZE = childCursor.getString(4);

                            final boolean isDir = Document.MIME_TYPE_DIR.equals(COLUMN_MIME_TYPE);

                            // A storage folder is filtered the way a folder on the device is:
                            // without it every file the provider knows about is listed, and each
                            // one costs a row, a sort and a cover.
                            if (!isDisplayAll && COLUMN_DISPLAY_NAME != null) {
                                if (COLUMN_DISPLAY_NAME.startsWith(".")) {
                                    continue;
                                }
                                if (!isDir && !ExtUtils.isBrowseSupported(COLUMN_DISPLAY_NAME)) {
                                    continue;
                                }
                            }

                            FileMeta meta = new FileMeta();
                            meta.setAuthor(SearchFragment2.EMPTY_ID);

                            final Uri newNode = DocumentsContract.buildDocumentUriUsingTree(uri, COLUMN_DOCUMENT_ID);
                            meta.setPath(newNode.toString());

                            if (isDir) {
                                meta.setCusType(FileMetaAdapter.DISPLAY_TYPE_DIRECTORY);
                                meta.setPathTxt(COLUMN_DISPLAY_NAME);
                                meta.setTitle(COLUMN_DISPLAY_NAME);

                            } else {
                                try {
                                    if (COLUMN_SIZE != null) {
                                        long size = Long.parseLong(COLUMN_SIZE);
                                        meta.setSize(size);
                                        meta.setSizeTxt(ExtUtils.readableFileSize(size));
                                    }
                                    if (COLUMN_LAST_MODIFIED != null) {
                                        long date = Long.parseLong(COLUMN_LAST_MODIFIED);
                                        meta.setDate(date);
                                        meta.setDateTxt(ExtUtils.getDateFormat(date));
                                    }
                                } catch (Exception e) {
                                    LOG.e(e);
                                }
                                meta.setExt(ExtUtils.getFileExtension(COLUMN_DISPLAY_NAME));

                                if (BookType.FB2.is(COLUMN_DISPLAY_NAME)) {
                                    meta.setTitle(TxtUtils.encode1251(COLUMN_DISPLAY_NAME));
                                } else {
                                    meta.setTitle(COLUMN_DISPLAY_NAME);
                                }
                                // The row carries its own name: left empty, every binding of it
                                // asks the database for a record a storage file never has.
                                meta.setPathTxt(meta.getTitle());

                            }
                            items.add(meta);

                        }
                    } finally {
                        closeQuietly(childCursor);
                    }
                }
                return items;

            } else {
                boolean isDisplayAllFilesInFolder = AppProfile.DOWNLOADS_DIR.getPath()
                                                                            .equals(AppState.get().displayPath) || AppState.get().isDisplayAllFilesInFolder;
                LOG.d("isDisplayAllFilesInFolder1", isDisplayAllFilesInFolder);
                List<FileMeta> filesAndDirs =
                        SearchCore.getFilesAndDirs(AppState.get().displayPath, fragmentType == TYPE_DEFAULT,
                                isDisplayAllFilesInFolder);
                int allCount = filesAndDirs.size();
                ExtUtils.removeReadBooks(filesAndDirs);
                readCount = allCount - filesAndDirs.size();
                return filesAndDirs;
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return Collections.emptyList();
    }

    @Override public void populateDataInUI(List<FileMeta> items) {
        displayItems(items);
        showPathHeader();

        if (isRestorePos) {
            final int pos = rememberPos.get(AppState.get().displayPath) == null ? 0 :
                    rememberPos.get(AppState.get().displayPath);
            recyclerView.getLayoutManager()
                        .scrollToPosition(pos);
            LOG.d("rememberPos go", AppState.get().displayPath, pos);
        }

    }

    /**
     * The parent folder of a SAF document URI, derived from its encoded
     * document ID (for example {@code primary%3ADownload%2FBooks}).
     *
     * <p>Some providers (CIFS Documents Provider over SMB, for one) end
     * directory document IDs with a trailing {@code /}, encoded as
     * {@code %2F}. That trailing separator has to come off before looking
     * for the parent separator, otherwise cutting at the last {@code %2F}
     * only strips the slash and leaves the same folder behind, which the
     * provider then lists as empty. When the provider uses trailing
     * slashes, the parent keeps one too, except for the root, which is
     * the part up to and including {@code %3A}.
     *
     * @return the parent URI, or {@code null} when {@code path} is already
     *         the root or carries no encoded separator to derive a parent
     *         from
     */
    static String safParentPath(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        String trimmed = path;
        String trailing = "";
        while (endsWithIgnoreCase(trimmed, "%2F")) {
            trailing = trimmed.substring(trimmed.length() - 3);
            trimmed = trimmed.substring(0, trimmed.length() - 3);
        }
        int slash = Math.max(trimmed.lastIndexOf("%2F"), trimmed.lastIndexOf("%2f"));
        if (slash >= 0) {
            return trimmed.substring(0, slash) + trailing;
        }
        int colon = Math.max(trimmed.lastIndexOf("%3A"), trimmed.lastIndexOf("%3a"));
        if (colon >= 0 && colon + 3 < trimmed.length()) {
            return trimmed.substring(0, colon + 3);
        }
        return null;
    }

    private static boolean endsWithIgnoreCase(String value, String suffix) {
        return value.length() >= suffix.length()
                && value.regionMatches(true, value.length() - suffix.length(), suffix, 0,
                        suffix.length());
    }

    public boolean onBackAction() {
        if (AppState.get().isHideReadBook) {
            //IMG.clearMemoryCache();
            //IMG.clearDiscCache();
        }
        if (ExtUtils.isExteralSD(BookCSS.get().dirLastPath)) {
            String path = BookCSS.get().dirLastPath;
            LOG.d("pathBack before", path);
            String parent = safParentPath(path);
            LOG.d("pathBack after", String.valueOf(parent));
            if (parent == null) {
                // Already at the SAF root (or the document ID carries no
                // parent we can derive): let the caller handle Back.
                return false;
            }
            focusListAfterUpdate(0);
            displayAnyPath(parent);
            // Moving up consumes the press even when the parent is the
            // root; false is only for already being at the root.
            return true;

        } else {
            File file = new File(AppState.get().displayPath);
            String path = file.getParent();

            if (TxtUtils.isEmpty(path)) {
                return false;
            }

            if (TxtUtils.isEmpty(path) || !path.contains("/")) {
                path = Clouds.getPrefix(AppState.get().displayPath) + "/";
            }

            LOG.d("parent", path);

            Integer shown = rememberPos.get(path);
            focusListAfterUpdate(shown == null ? 0 : shown);
            displayAnyPath(path);
            isRestorePos = true;
            return true;
        }
    }

    public void displayAnyPath(String path) {
        if (TxtUtils.isEmpty(path)) {
            path = "/";
        }
        LOG.d("Display-path", path);
        isRestorePos = false;
        AppState.get().displayPath = path;
        BookCSS.get().dirLastPath = path;

        populate();
        updateOnGrantPanel();
    }

    /**
     * Here the notice is about the folder on screen: without the permission a folder of the
     * device's storage shows only the folders in it, never a book, even when other folders were
     * handed over through the picker. A folder handed over, a cloud and the app's own folder
     * show everything, and ask for nothing.
     */
    @Override protected boolean isAskingPermission(boolean canWrite, boolean safFolders) {
        return !canWrite && isHiddenWithoutPermission(AppState.get().displayPath);
    }

    @Override protected int permissionMessage() {
        return R.string.allow_access_to_see_files;
    }

    private boolean isHiddenWithoutPermission(String path) {
        if (TxtUtils.isEmpty(path) || ExtUtils.isExteralSD(path) || Clouds.isCloud(path) || getContext() == null) {
            return false;
        }
        File appFolder = getContext().getExternalFilesDir(null);
        if (appFolder != null && appFolder.getParentFile() != null
                && path.startsWith(appFolder.getParentFile().getPath())) {
            return false;
        }
        return path.startsWith("/storage/") || path.startsWith("/sdcard");
    }

    @TargetApi(Build.VERSION_CODES.KITKAT) public void closeQuietly(AutoCloseable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (RuntimeException rethrown) {
                throw rethrown;
            } catch (Exception ignored) {
            }
        }
    }

    public void displayItems(List<FileMeta> items) {
        itemsCount = items.size();
        if (searchAdapter == null) {
            return;
        }

        searchAdapter.clearItems();

        try {
            sortItems(items);
            Collections.sort(items, FileMetaComparators.DIRS);

        } catch (Exception e) {
            LOG.e(e);
        }

        for (int i = 0; i < items.size(); i++) {
            FileMeta m = items.get(i);
            if (m.getCusType() == null) {// directory
                LOG.d("DISPALY_TYPE_LAYOUT_TITLE_FOLDERS", i);
                FileMeta it = new FileMeta();
                it.setCusType(FileMetaAdapter.DISPALY_TYPE_LAYOUT_TITLE_NONE);
                items.add(i, it);
                break;
            }
        }

        searchAdapter.getItemsList()
                     .addAll(items);
        recyclerView.setAdapter(searchAdapter);

        scroller.postDelayed(new Runnable() {

            @Override public void run() {
                // To the end of the path, as fullScroll did, but leaving the focus where it is:
                // fullScroll handed it to the last folder of the path, away from the list
                View row = scroller.getChildAt(0);
                if (row != null) {
                    scroller.smoothScrollTo(Math.max(0, row.getWidth() - scroller.getWidth()), 0);
                }
            }

        }, 100);

        if (new File(AppState.get().displayPath, MdContext.SUMMARY_MD).isFile()) {
            openAsBook.setVisibility(View.VISIBLE);
        } else if (FolderContext.isFolderWithImage(items)) {
            openAsBook.setVisibility(View.VISIBLE);
        } else {
            openAsBook.setVisibility(View.GONE);
        }

    }

    public void showPathHeader() {
        paths.removeAllViews();

        if (TYPE_SELECT_FILE_OR_FOLDER == fragmentType) {
            editPath.setText(AppState.get().displayPath);
        }

        if (ExtUtils.isExteralSD(AppState.get().displayPath)) {
            String id = ExtUtils.getExtSDDisplayName(getContext(), AppState.get().displayPath);

            TextView slash = new TextView(getActivity());
            slash.setText(id);
            slash.setTextColor(pathInk());
            paths.addView(slash);
        } else {

            final String prefix = Clouds.getPrefix(AppState.get().displayPath);
            final String path = Clouds.getPath(AppState.get().displayPath);
            final String name = Clouds.getPrefixName(AppState.get().displayPath);

            final String[] split = path.split("/");

            // A cloud is named, because the path alone would not say which one it is. The
            // device's own storage needs no such word in front of it.
            if (Clouds.isCloud(AppState.get().displayPath)) {
                TextView nameView = new TextView(getActivity());
                if (split.length == 0) {
                    nameView.setText(name + ": " + Clouds.get()
                                                         .getUserLogin(AppState.get().displayPath) + " ");
                } else {
                    nameView.setText(name + ":");
                }
                nameView.setTextColor(pathInk());
                nameView.setOnClickListener(new OnClickListener() {

                    @Override public void onClick(View v) {
                        displayAnyPath(prefix + "/");
                    }
                });
                paths.addView(nameView);
            }

            if (split.length == 0 && Clouds.isCloud(AppState.get().displayPath)) {
                TextView logout = new TextView(getActivity());
                logout.setText(TxtUtils.underline(getActivity().getString(R.string.logout)));
                logout.setTextColor(pathInk());
                logout.setOnClickListener(new OnClickListener() {

                    @Override public void onClick(View v) {
                        new AsyncProgressTask<Boolean>() {

                            @Override public Context getContext() {
                                return getActivity();
                            }

                            @Override protected Boolean doInBackground(Object... params) {
                                try {
                                    Clouds.get()
                                          .logout(AppState.get().displayPath);
                                } catch (Exception e) {
                                    return false;
                                }
                                return true;
                            }

                            @Override protected void onPostExecute(Boolean result) {
                                super.onPostExecute(result);
                                displayAnyPath(AppProfile.DOWNLOADS_DIR.getPath());
                            }

                        }.execute();
                    }
                });
                paths.addView(logout);
            }

            pasteFrom.setOnClickListener(
                    v -> ShareDialog.dirLongPress(getActivity(), AppState.get().displayPath, () -> resetFragment()));
            Views.visible(pasteFrom, TempHolder.get().copyFromPath != null);

            for (int i = 0; i < split.length; i++) {
                final int index = i;
                String part = split[i];
                if (TxtUtils.isEmpty(part)) {
                    continue;
                }
                // The whole path reads as one line, dividers and all, and sits close: the
                // spaces the dividers used to be padded with pulled it apart.
                TextView slash = new TextView(getActivity());
                slash.setText("/");
                slash.setPadding(Dips.DP_2, 0, Dips.DP_2, 0);
                slash.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                slash.setTextColor(pathInk());

                TextView item = new TextView(getActivity());
                item.setText(part);
                item.setGravity(Gravity.CENTER);
                item.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                item.setTextColor(pathInk());
                item.setSingleLine();
                TypedValue outValue = new TypedValue();
                getContext().getTheme()
                            .resolveAttribute(android.R.attr.selectableItemBackground, outValue, true);
                item.setBackgroundResource(outValue.resourceId);

                if (i == split.length - 1) {
                    item.setMinimumWidth(Dips.DP_40);
                    item.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
                }

                item.setOnClickListener(new OnClickListener() {

                    @Override public void onClick(View v) {

                        IMG.clearMemoryCache();
                        IMG.clearDiscCache();

                        StringBuilder builder = new StringBuilder();
                        for (int j = 0; j <= index; j++) {
                            builder.append("/");
                            builder.append(split[j]);
                        }
                        String itemPath = builder.toString();
                        itemPath = TxtUtils.replaceFirst(itemPath, "//", "/");
                        String pathFull = prefix + itemPath;
                        pathFull = pathFull.replace("://", ":/");
                        displayAnyPath(pathFull);
                        isRestorePos = true;
                    }
                });

                item.setOnLongClickListener(new OnLongClickListener() {

                    @Override public boolean onLongClick(View v) {
                        StringBuilder builder = new StringBuilder();
                        for (int j = 0; j <= index; j++) {
                            builder.append("/");
                            builder.append(split[j]);
                        }
                        String itemPath = builder.toString();
                        itemPath = TxtUtils.replaceFirst(itemPath, "//", "/");
                        String pathFull = prefix + itemPath;
                        pathFull = pathFull.replace("://", ":/");

                        //deleteFolderPopup(getActivity(), pathFull);
                        Dialogs.showEditDialog2(getActivity(), getString(R.string.go_to_the_folder), pathFull,
                                new ResultResponse<String>() {
                                    @Override public boolean onResultRecive(String path1) {
                                        displayAnyPath(path1);
                                        return false;
                                    }
                                });

                        return false;
                    }
                });

                paths.addView(slash);
                paths.addView(item, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));

            }

            // The count belongs to the path it follows, and is set in the same weight: the
            // brackets it used to be kept in only fenced it off from the line.
            TextView stub = new TextView(getActivity());

            if (AppState.get().isHideReadBook) {
                stub.setText("  " + (itemsCount + readCount) + "/" + readCount);
            } else {
                stub.setText("  " + itemsCount);
            }
            stub.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            stub.setTextColor(pathInk());
            stub.setSingleLine();
            paths.addView(stub);

            Apps.accessibilityText(getActivity(), split[split.length - 1], getString(R.string.folder_selected),
                    "" + itemsCount);

        }

        if (AppDB.get()
                 .isStarFolder(AppState.get().displayPath)) {
            starIcon.setImageResource(R.drawable.glyphicons_13_heart);
        } else {
            starIcon.setImageResource(R.drawable.glyphicons_9_heart_empty);
        }
        TintUtil.setTintImageWithAlpha(starIcon, Color.WHITE);

        starIcon.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                FileMeta fileMeta = AppDB.get()
                                         .getOrCreate(AppState.get().displayPath);
                fileMeta.setCusType(FileMetaAdapter.DISPLAY_TYPE_DIRECTORY);
                fileMeta.setPathTxt(ExtUtils.getFileName(AppState.get().displayPath));
                DefaultListeners.getOnStarClick(getActivity())
                                .onResultRecive(fileMeta, null);
                if (AppDB.get()
                         .isStarFolder(AppState.get().displayPath)) {
                    starIcon.setImageResource(R.drawable.glyphicons_13_heart);
                } else {
                    starIcon.setImageResource(R.drawable.glyphicons_9_heart_empty);
                }
            }
        });

        final String ldir = FolderContext.genarateXML(searchAdapter.getItemsList(), AppState.get().displayPath, false)
                                         .toString();
        if (AppDB.get()
                 .isStarFolder(ldir)) {
            starIconDir.setImageResource(R.drawable.glyphicons_13_heart);
        } else {
            starIconDir.setImageResource(R.drawable.glyphicons_9_heart_empty);
        }
        TintUtil.setTintImageWithAlpha(starIconDir, openAsBookInk());

        starIconDir.setOnClickListener(new OnClickListener() {

            @Override public void onClick(View v) {
                File genarateXMLBook =
                        FolderContext.genarateXML(searchAdapter.getItemsList(), AppState.get().displayPath, true);

                FileMeta fileMeta = AppDB.get()
                                         .getOrCreate(genarateXMLBook.getPath());
                FileMetaCore.createMetaIfNeed(genarateXMLBook.getPath(), false);
                DefaultListeners.getOnStarClick(getActivity())
                                .onResultRecive(fileMeta, null);
                if (AppDB.get()
                         .isStarFolder(ldir)) {
                    starIconDir.setImageResource(R.drawable.glyphicons_13_heart);
                } else {
                    starIconDir.setImageResource(R.drawable.glyphicons_9_heart_empty);
                }
                TintUtil.setTintImageWithAlpha(starIconDir, openAsBookInk());
            }
        });

    }

    private void deleteFolderPopup(Activity a, String path) {

        AlertDialogs.showOkDialog(a, getString(R.string.delete_the_directory_all_the_files_in_the_directory_),
                new Runnable() {
                    @Override public void run() {
                        // A folder of books can take seconds to delete: off the main thread, or
                        // the app hangs (ANR). The task shows the success or fail toast itself.
                        new AsyncProgressResultToastTask(a, result -> {
                            if (isAdded()) {
                                resetFragment();
                            }
                            return false;
                        }) {

                            @Override protected Boolean doInBackground(Object... objects) {
                                try {
                                    if (Clouds.isLibreraSyncRootFolder(path)) {
                                        GFile.deleteRemoteFile(new File(path));
                                    }
                                    return ExtUtils.deleteRecursive(new File(path));
                                } catch (Exception e) {
                                    LOG.e(e);
                                    return false;
                                }
                            }

                        }.execute();

                    }
                });

    }

    /**
     * A folder of the device's own storage as the storage menu names it: the storage by name and
     * the folders in it after - Internal storage/Download/Books - as the Download entry above it
     * reads. A folder elsewhere keeps its path.
     */
    private String internalStorageLabel(String path) {
        String root = Environment.getExternalStorageDirectory().getPath();
        if (path.equals(root) || path.startsWith(root + "/")) {
            return getString(R.string.internal_storage) + path.substring(root.length());
        }
        return path;
    }

    public void onGridList() {
        onGridList(AppState.get().broseMode, onListGrid, searchAdapter, null);

    }

    private void popupMenu(final ImageView onGridList) {
        MyPopupMenu p = new MyPopupMenu(getActivity(), onGridList);
        PopupHelper.addPROIcon(p, getActivity());

        List<Integer> names = Arrays.asList(R.string.list, R.string.compact, R.string.grid, R.string.cover);
        final List<Integer> icons = Arrays.asList(R.drawable.my_glyphicons_114_paragraph_justify,
                R.drawable.my_glyphicons_114_justify_compact, R.drawable.glyphicons_157_thumbnails,
                R.drawable.glyphicons_158_thumbnails_small);
        final List<Integer> actions =
                Arrays.asList(AppState.MODE_LIST, AppState.MODE_LIST_COMPACT, AppState.MODE_GRID, AppState.MODE_COVERS);

        p.getMenu()
         .addCheckbox(getString(R.string.folder_preview), AppState.get().isFolderPreview,
                 new CompoundButton.OnCheckedChangeListener() {
                     @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                         AppState.get().isFolderPreview = isChecked;

                         populate();
                     }
                 });

        p.getMenu()
         .addCheckbox(getString(R.string.show_hidden), AppState.get().isDisplayAllFilesInFolder,
                 new CompoundButton.OnCheckedChangeListener() {
                     @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                         AppState.get().isDisplayAllFilesInFolder = isChecked;

                         populate();
                     }
                 });
        // Reading a cover out of a book on added storage means copying the book out of the
        // document provider first, so it is the user who says whether it is worth it.
        p.getMenu()
         .addCheckbox(getString(R.string.show_storage_book_covers), AppState.get().isSafBookCovers,
                 new CompoundButton.OnCheckedChangeListener() {
                     @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                         AppState.get().isSafBookCovers = isChecked;

                         populate();
                     }
                 });
        p.getMenu()
         .addCheckbox(getString(R.string.hide_read_books), AppState.get().isHideReadBook,
                 new CompoundButton.OnCheckedChangeListener() {
                     @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                         AppState.get().isHideReadBook = isChecked;
                         TempHolder.listHash++;

                         populate();
                     }
                 });

        for (int i = 0; i < names.size(); i++) {
            final int index = i;
            p.getMenu()
             .add(names.get(i))
             .setIcon(icons.get(i))
             .setOnMenuItemClickListener(new OnMenuItemClickListener() {

                 @Override public boolean onMenuItemClick(MenuItem item) {
                     AppState.get().broseMode = actions.get(index);
                     onGridList.setImageResource(icons.get(index));
                     onGridList();
                     return false;
                 }
             });
        }

        p.show();

    }

    @Override public boolean isBackPressed() {
        return onBackAction();
    }

    public void setOnPositiveAction(ResultResponse<String> onPositiveAction) {
        this.onPositiveAction = onPositiveAction;
    }

    public void setOnCloseAction(ResultResponse<String> onCloseAction) {
        this.onCloseAction = onCloseAction;
    }

    @Override public void notifyFragment() {
        if (searchAdapter != null) {
            searchAdapter.notifyDataSetChanged();
        }

    }

    @Override public void resetFragment() {
        LOG.d("Browse resetFragment");
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                onGridList();
                populate();
            }
        }, 150);

    }

}
